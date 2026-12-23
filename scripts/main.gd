extends Node3D

## Ashen Reach 3D — control fix + richer arena + VFX polish
const MOB_COUNT := 10
const HERO_SPEED := 6.2
const MOB_SPEED := 2.15

var hero: CharacterBody3D
var camera: Camera3D
var mobs: Array[Node3D] = []
var hp := 100.0
var xp := 0
var level := 1
var kills := 0
var shards := 0
var attack_cd := 0.0
var nova_cd := 0.0
var move_vector := Vector2.ZERO
var joystick_touch := -1
var joystick_origin := Vector2.ZERO
var hud: Label
var joystick_knob: ColorRect
var hero_visual: Node3D
var sword_pivot: Node3D
var hero_left_leg: Node3D
var hero_right_leg: Node3D
var hero_left_arm: Node3D
var hero_right_arm: Node3D
var hero_anim_time := 0.0
var attack_anim := 0.0
var attack_hit_done := false
var camera_shake := 0.0
var hurt_flash := 0.0
var damage_vignette: ColorRect
var fx_root: Node3D

func _ready() -> void:
	_build_world()
	_build_hero()
	_build_camera()
	_build_ui()
	for i in MOB_COUNT:
		_spawn_mob()

func _mat(c: Color, r := 0.85, m := 0.0, em := Color.BLACK, ee := 0.0) -> StandardMaterial3D:
	var mat := StandardMaterial3D.new()
	mat.albedo_color = c
	mat.roughness = r
	mat.metallic = m
	if ee > 0.0:
		mat.emission_enabled = true
		mat.emission = em
		mat.emission_energy_multiplier = ee
	return mat

func _box(parent: Node3D, n: String, pos: Vector3, size: Vector3, mat: Material) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	mi.name = n
	var mesh := BoxMesh.new()
	mesh.size = size
	mi.mesh = mesh
	mi.material_override = mat
	mi.position = pos
	parent.add_child(mi)
	return mi

func _sph(parent: Node3D, n: String, pos: Vector3, sc: Vector3, mat: Material) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	mi.name = n
	var mesh := SphereMesh.new()
	mesh.radius = 0.5
	mesh.height = 1.0
	mi.mesh = mesh
	mi.scale = sc
	mi.material_override = mat
	mi.position = pos
	parent.add_child(mi)
	return mi

func _cap(parent: Node3D, n: String, pos: Vector3, rad: float, h: float, mat: Material) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	mi.name = n
	var mesh := CapsuleMesh.new()
	mesh.radius = rad
	mesh.height = h
	mi.mesh = mesh
	mi.material_override = mat
	mi.position = pos
	parent.add_child(mi)
	return mi

func _cyl(parent: Node3D, n: String, pos: Vector3, rad: float, h: float, mat: Material) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	mi.name = n
	var mesh := CylinderMesh.new()
	mesh.top_radius = rad
	mesh.bottom_radius = rad
	mesh.height = h
	mi.mesh = mesh
	mi.material_override = mat
	mi.position = pos
	parent.add_child(mi)
	return mi

func _pivot(parent: Node3D, n: String, pos: Vector3) -> Node3D:
	var p := Node3D.new()
	p.name = n
	p.position = pos
	parent.add_child(p)
	return p

func _build_world() -> void:
	fx_root = Node3D.new()
	add_child(fx_root)
	var floor_mat := _mat(Color(0.09, 0.11, 0.125), 0.92)
	var stone := _mat(Color(0.22, 0.24, 0.25), 0.88)
	var worn := _mat(Color(0.30, 0.31, 0.29), 0.9)
	var ash := _mat(Color(0.14, 0.12, 0.10), 0.98)
	var ember := _mat(Color(0.9, 0.25, 0.05), 0.4, 0.0, Color(1.0, 0.3, 0.05), 2.2)

	var floor := StaticBody3D.new()
	add_child(floor)
	_box(floor, "Floor", Vector3(0, -0.4, 0), Vector3(100, 0.6, 100), floor_mat)
	var col := CollisionShape3D.new()
	var sh := BoxShape3D.new()
	sh.size = Vector3(100, 0.6, 100)
	col.shape = sh
	col.position.y = -0.4
	floor.add_child(col)

	for i in range(-12, 13):
		_box(self, "SX", Vector3(i * 3.5, -0.08, 0), Vector3(0.04, 0.015, 86), stone)
		_box(self, "SZ", Vector3(0, -0.08, i * 3.5), Vector3(86, 0.015, 0.04), stone)

	for i in 16:
		var a := randf() * TAU
		var r := randf_range(5.0, 28.0)
		_box(self, "Ash", Vector3(cos(a) * r, -0.05, sin(a) * r), Vector3(randf_range(1.2, 3.2), 0.04, randf_range(1.2, 3.2)), ash)

	# Outer broken walls
	for i in 24:
		var a := float(i) / 24.0 * TAU
		var radius := 32.0 + randf_range(-1.2, 1.2)
		var wall := StaticBody3D.new()
		wall.position = Vector3(cos(a) * radius, 1.5, sin(a) * radius)
		wall.rotation.y = a + PI * 0.5
		add_child(wall)
		if i % 5 != 0:
			var h := randf_range(2.2, 4.0)
			_box(wall, "W", Vector3.ZERO, Vector3(2.8, h, 1.1), stone)
			_box(wall, "Cap", Vector3(0, h * 0.5 + 0.12, 0), Vector3(3.0, 0.3, 1.25), worn)
			var wc := CollisionShape3D.new()
			var ws := BoxShape3D.new()
			ws.size = Vector3(2.8, h, 1.1)
			wc.shape = ws
			wall.add_child(wc)
		else:
			_box(wall, "GL", Vector3(-1.4, 1.1, 0), Vector3(0.7, 2.2, 0.7), stone)
			_box(wall, "GR", Vector3(1.4, 1.1, 0), Vector3(0.7, 2.2, 0.7), stone)

	# Columns
	for i in 14:
		var a := float(i) * 2.399
		var radius := 8.5 + float(i % 4) * 4.0
		var pillar := StaticBody3D.new()
		pillar.position = Vector3(cos(a) * radius, 0, sin(a) * radius)
		add_child(pillar)
		var h := randf_range(2.0, 3.6)
		_cyl(pillar, "Col", Vector3(0, h * 0.5, 0), 0.4, h, stone)
		_box(pillar, "Base", Vector3(0, 0.18, 0), Vector3(1.1, 0.36, 1.1), worn)
		if randf() > 0.4:
			_box(pillar, "Top", Vector3(0, h + 0.12, 0), Vector3(0.95, 0.3, 0.95), worn)
		var pc := CollisionShape3D.new()
		var ps := CylinderShape3D.new()
		ps.radius = 0.48
		ps.height = h
		pc.shape = ps
		pc.position.y = h * 0.5
		pillar.add_child(pc)
		if i % 4 == 0:
			_sph(pillar, "Ember", Vector3(0, h + 0.35, 0), Vector3(0.16, 0.16, 0.16), ember)
			var light := OmniLight3D.new()
			light.light_color = Color(1.0, 0.45, 0.12)
			light.light_energy = 1.5
			light.omni_range = 5.5
			light.position = Vector3(0, h + 0.45, 0)
			pillar.add_child(light)

	# Debris
	for i in 22:
		var a := randf() * TAU
		var r := randf_range(6.0, 26.0)
		var pile := Node3D.new()
		pile.position = Vector3(cos(a) * r, 0, sin(a) * r)
		pile.rotation.y = randf() * TAU
		add_child(pile)
		for j in randi_range(2, 4):
			_box(pile, "R", Vector3(randf_range(-0.5, 0.5), 0.12 + j * 0.07, randf_range(-0.5, 0.5)),
				Vector3(randf_range(0.3, 0.8), randf_range(0.18, 0.45), randf_range(0.3, 0.7)), stone)

	# Cover barriers
	for i in 7:
		var a := float(i) / 7.0 * TAU + 0.35
		var r := 13.5 + float(i % 3) * 3.0
		var b := StaticBody3D.new()
		b.position = Vector3(cos(a) * r, 0.4, sin(a) * r)
		b.rotation.y = a + PI * 0.5
		add_child(b)
		_box(b, "B", Vector3.ZERO, Vector3(3.0, 0.85, 0.5), stone)
		var bc := CollisionShape3D.new()
		var bs := BoxShape3D.new()
		bs.size = Vector3(3.0, 0.85, 0.5)
		bc.shape = bs
		b.add_child(bc)

	_box(self, "Center", Vector3(0, -0.05, 0), Vector3(7.5, 0.1, 7.5), worn)

	var we := WorldEnvironment.new()
	var env := Environment.new()
	env.background_mode = Environment.BG_COLOR
	env.background_color = Color(0.018, 0.022, 0.03)
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.ambient_light_color = Color(0.32, 0.36, 0.42)
	env.ambient_light_energy = 0.55
	env.fog_enabled = true
	env.fog_light_color = Color(0.08, 0.1, 0.14)
	env.fog_density = 0.016
	env.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env.glow_enabled = true
	env.glow_intensity = 0.3
	we.environment = env
	add_child(we)

	var sun := DirectionalLight3D.new()
	sun.rotation_degrees = Vector3(-52, -38, 0)
	sun.light_color = Color(0.72, 0.78, 0.95)
	sun.light_energy = 1.25
	sun.shadow_enabled = true
	add_child(sun)
	var fill := DirectionalLight3D.new()
	fill.rotation_degrees = Vector3(-20, 140, 0)
	fill.light_color = Color(0.35, 0.45, 0.7)
	fill.light_energy = 0.32
	add_child(fill)

	# Ambient embers
	var particles := GPUParticles3D.new()
	particles.amount = 40
	particles.lifetime = 5.5
	particles.preprocess = 1.5
	particles.visibility_aabb = AABB(Vector3(-40, -2, -40), Vector3(80, 18, 80))
	var ppm := ParticleProcessMaterial.new()
	ppm.direction = Vector3(0, 1, 0)
	ppm.spread = 180.0
	ppm.initial_velocity_min = 0.12
	ppm.initial_velocity_max = 0.5
	ppm.gravity = Vector3(0, 0.06, 0)
	ppm.scale_min = 0.04
	ppm.scale_max = 0.11
	ppm.color = Color(0.75, 0.35, 0.1, 0.65)
	particles.process_material = ppm
	var dm := SphereMesh.new()
	dm.radius = 0.5
	dm.height = 1.0
	var dm_mat := StandardMaterial3D.new()
	dm_mat.albedo_color = Color(1.0, 0.5, 0.15, 0.55)
	dm_mat.emission_enabled = true
	dm_mat.emission = Color(1.0, 0.4, 0.1)
	dm_mat.emission_energy_multiplier = 1.4
	dm_mat.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	dm.material = dm_mat
	particles.draw_pass_1 = dm
	particles.position = Vector3(0, 2, 0)
	add_child(particles)

func _build_hero() -> void:
	hero = CharacterBody3D.new()
	add_child(hero)
	hero_visual = Node3D.new()
	hero.add_child(hero_visual)
	var steel := _mat(Color(0.48, 0.57, 0.63), 0.24, 0.88)
	var dark := _mat(Color(0.10, 0.16, 0.22), 0.32, 0.72)
	var leather := _mat(Color(0.19, 0.075, 0.035))
	var cloth := _mat(Color(0.08, 0.19, 0.29))
	var skin := _mat(Color(0.58, 0.39, 0.29))
	var gold := _mat(Color(0.72, 0.48, 0.18), 0.28, 0.72)

	hero_left_leg = _pivot(hero_visual, "LL", Vector3(-0.19, 0.43, 0))
	hero_right_leg = _pivot(hero_visual, "RL", Vector3(0.19, 0.43, 0))
	_cap(hero_left_leg, "G", Vector3(0, -0.12, 0), 0.11, 0.48, steel)
	_cap(hero_right_leg, "G", Vector3(0, -0.12, 0), 0.11, 0.48, steel)
	_sph(hero_left_leg, "K", Vector3(0, 0.02, 0.11), Vector3(0.16, 0.14, 0.10), gold)
	_sph(hero_right_leg, "K", Vector3(0, 0.02, 0.11), Vector3(0.16, 0.14, 0.10), gold)
	_box(hero_left_leg, "B", Vector3(0, -0.34, 0.09), Vector3(0.24, 0.16, 0.36), leather)
	_box(hero_right_leg, "B", Vector3(0, -0.34, 0.09), Vector3(0.24, 0.16, 0.36), leather)

	_cap(hero_visual, "Mail", Vector3(0, 0.96, 0), 0.32, 0.98, dark)
	_box(hero_visual, "Chest", Vector3(0, 1.04, 0), Vector3(0.65, 0.56, 0.42), steel)
	_sph(hero_visual, "Breast", Vector3(0, 1.12, 0.225), Vector3(0.48, 0.39, 0.16), steel)
	_box(hero_visual, "Coat", Vector3(0, 0.94, 0.225), Vector3(0.34, 0.58, 0.035), cloth)
	_box(hero_visual, "Belt", Vector3(0, 0.68, 0), Vector3(0.68, 0.11, 0.44), leather)
	_box(hero_visual, "Buckle", Vector3(0, 0.69, 0.24), Vector3(0.13, 0.13, 0.04), gold)
	_sph(hero_visual, "Face", Vector3(0, 1.63, 0), Vector3(0.25, 0.29, 0.24), skin)
	_sph(hero_visual, "Helm", Vector3(0, 1.82, 0), Vector3(0.30, 0.18, 0.28), steel)
	_box(hero_visual, "Visor", Vector3(0, 1.76, 0.24), Vector3(0.34, 0.07, 0.04), dark)
	_box(hero_visual, "Crest", Vector3(0, 2.02, 0), Vector3(0.07, 0.2, 0.08), gold)

	hero_left_arm = _pivot(hero_visual, "LA", Vector3(-0.38, 1.27, 0))
	hero_right_arm = _pivot(hero_visual, "RA", Vector3(0.38, 1.27, 0))
	_cap(hero_left_arm, "S", Vector3(0, -0.24, 0), 0.13, 0.52, cloth)
	_cap(hero_right_arm, "S", Vector3(0, -0.24, 0), 0.13, 0.52, cloth)
	_sph(hero_visual, "LP", Vector3(-0.4, 1.28, 0), Vector3(0.22, 0.17, 0.22), steel)
	_sph(hero_visual, "RP", Vector3(0.4, 1.28, 0), Vector3(0.22, 0.17, 0.22), steel)
	_cap(hero_left_arm, "V", Vector3(0, -0.38, 0.08), 0.145, 0.28, steel)
	_cap(hero_right_arm, "V", Vector3(0, -0.38, 0.08), 0.145, 0.28, steel)

	sword_pivot = Node3D.new()
	sword_pivot.position = Vector3(0, -0.48, 0.04)
	hero_right_arm.add_child(sword_pivot)
	_box(sword_pivot, "Grip", Vector3(0, -0.18, 0), Vector3(0.09, 0.32, 0.09), leather)
	_box(sword_pivot, "Guard", Vector3(0, -0.02, 0), Vector3(0.34, 0.07, 0.12), gold)
	_box(sword_pivot, "Blade", Vector3(0, 0.48, 0), Vector3(0.13, 0.92, 0.055), steel)
	_sph(sword_pivot, "Pommel", Vector3(0, -0.36, 0), Vector3(0.13, 0.13, 0.13), gold)
	_box(hero_visual, "Cloak", Vector3(0, 0.98, -0.28), Vector3(0.56, 0.92, 0.09), leather)

	var c := CollisionShape3D.new()
	var cs := CapsuleShape3D.new()
	cs.radius = 0.4
	cs.height = 1.95
	c.shape = cs
	c.position.y = 0.98
	hero.add_child(c)

func _build_camera() -> void:
	camera = Camera3D.new()
	camera.projection = Camera3D.PROJECTION_ORTHOGONAL
	camera.size = 18.0
	camera.position = Vector3(0, 16.5, -16.5)
	camera.current = true
	add_child(camera)
	camera.look_at(Vector3(0, 0.6, 0), Vector3.UP)

func _build_ui() -> void:
	var layer := CanvasLayer.new()
	add_child(layer)
	var root := Control.new()
	root.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	root.mouse_filter = Control.MOUSE_FILTER_PASS
	layer.add_child(root)

	damage_vignette = ColorRect.new()
	damage_vignette.color = Color(0.55, 0.02, 0.02, 0.0)
	damage_vignette.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	damage_vignette.mouse_filter = Control.MOUSE_FILTER_IGNORE
	root.add_child(damage_vignette)

	var panel := ColorRect.new()
	panel.color = Color(0.02, 0.03, 0.05, 0.82)
	panel.set_anchors_preset(Control.PRESET_TOP_WIDE)
	panel.offset_left = 8
	panel.offset_top = 8
	panel.offset_right = -8
	panel.offset_bottom = 78
	panel.mouse_filter = Control.MOUSE_FILTER_IGNORE
	root.add_child(panel)

	hud = Label.new()
	hud.set_anchors_preset(Control.PRESET_FULL_RECT)
	hud.offset_left = 8
	hud.offset_top = 8
	hud.offset_right = -8
	hud.offset_bottom = -8
	hud.add_theme_font_size_override("font_size", 15)
	hud.add_theme_color_override("font_color", Color(0.96, 0.88, 0.73))
	hud.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	panel.add_child(hud)

	var jpad := Control.new()
	jpad.set_anchors_preset(Control.PRESET_BOTTOM_LEFT)
	jpad.offset_left = 18
	jpad.offset_top = -166
	jpad.offset_right = 166
	jpad.offset_bottom = -18
	jpad.mouse_filter = Control.MOUSE_FILTER_STOP
	root.add_child(jpad)
	var ring := ColorRect.new()
	ring.color = Color(0.35, 0.38, 0.4, 0.28)
	ring.position = Vector2(8, 8)
	ring.size = Vector2(132, 132)
	ring.mouse_filter = Control.MOUSE_FILTER_IGNORE
	jpad.add_child(ring)
	joystick_knob = ColorRect.new()
	joystick_knob.color = Color(0.78, 0.67, 0.47, 0.92)
	joystick_knob.position = Vector2(50, 50)
	joystick_knob.size = Vector2(48, 48)
	joystick_knob.mouse_filter = Control.MOUSE_FILTER_IGNORE
	jpad.add_child(joystick_knob)

	_btn(root, "⚔  УДАР", Vector2(-142, -150), _attack)
	_btn(root, "✦  МАГИЯ", Vector2(-142, -78), _nova)

func _btn(parent: Control, title: String, off: Vector2, cb: Callable) -> void:
	var b := Button.new()
	b.text = title
	b.set_anchors_preset(Control.PRESET_BOTTOM_RIGHT)
	b.offset_left = off.x
	b.offset_top = off.y
	b.offset_right = off.x + 124
	b.offset_bottom = off.y + 62
	b.add_theme_font_size_override("font_size", 17)
	b.add_theme_color_override("font_color", Color(1.0, 0.9, 0.72))
	var st := StyleBoxFlat.new()
	st.bg_color = Color(0.16, 0.14, 0.12, 0.96)
	st.border_color = Color(0.65, 0.53, 0.34)
	st.set_border_width_all(2)
	st.set_corner_radius_all(12)
	b.add_theme_stylebox_override("normal", st)
	b.pressed.connect(cb)
	parent.add_child(b)

func _spawn_mob() -> void:
	var mob := CharacterBody3D.new()
	var angle := randf() * TAU
	var radius := randf_range(12.0, 24.0)
	mob.position = Vector3(cos(angle) * radius, 0, sin(angle) * radius)
	var visual := Node3D.new()
	mob.add_child(visual)
	var hide := _mat(Color(0.16, 0.035, 0.028), 0.9)
	var flesh := _mat(Color(0.39, 0.09, 0.055), 0.82)
	var bone := _mat(Color(0.58, 0.43, 0.30), 0.9)
	var ember := _mat(Color(0.95, 0.1, 0.015), 0.5, 0.0, Color(0.95, 0.025, 0.005), 2.4)
	_cap(visual, "T", Vector3(0, 0.78, 0), 0.34, 1.35, hide)
	_sph(visual, "S", Vector3(0, 1.55, 0.02), Vector3(0.34, 0.3, 0.3), bone)
	_box(visual, "J", Vector3(0, 1.39, 0.22), Vector3(0.25, 0.11, 0.17), flesh)
	_sph(visual, "H", Vector3(0, 1.04, 0.34), Vector3(0.12, 0.14, 0.07), ember)
	_sph(visual, "EL", Vector3(-0.105, 1.57, 0.285), Vector3(0.07, 0.055, 0.035), ember)
	_sph(visual, "ER", Vector3(0.105, 1.57, 0.285), Vector3(0.07, 0.055, 0.035), ember)
	var hl := _box(visual, "HL", Vector3(-0.22, 1.83, 0), Vector3(0.09, 0.42, 0.09), bone)
	hl.rotation.z = deg_to_rad(-25)
	var hr := _box(visual, "HR", Vector3(0.22, 1.83, 0), Vector3(0.09, 0.42, 0.09), bone)
	hr.rotation.z = deg_to_rad(25)
	var al := _pivot(visual, "AL", Vector3(-0.36, 1.16, 0))
	var ar := _pivot(visual, "AR", Vector3(0.36, 1.16, 0))
	_cap(al, "A", Vector3(0, -0.28, 0), 0.12, 0.62, flesh)
	_cap(ar, "A", Vector3(0, -0.28, 0), 0.12, 0.62, flesh)
	_box(al, "C", Vector3(0, -0.61, 0.05), Vector3(0.14, 0.23, 0.14), bone)
	_box(ar, "C", Vector3(0, -0.61, 0.05), Vector3(0.14, 0.23, 0.14), bone)
	var ll := _pivot(visual, "LL", Vector3(-0.17, 0.43, 0))
	var lr := _pivot(visual, "LR", Vector3(0.17, 0.43, 0))
	_cap(ll, "L", Vector3(0, -0.15, 0), 0.13, 0.5, hide)
	_cap(lr, "L", Vector3(0, -0.15, 0), 0.13, 0.5, hide)
	mob.set_meta("visual", visual)
	mob.set_meta("arms", [al, ar])
	mob.set_meta("legs", [ll, lr])
	mob.set_meta("anim", randf() * TAU)
	mob.set_meta("hp", 70.0 + level * 4.0)
	mob.set_meta("attack_cd", randf_range(0.4, 1.4))
	mob.set_meta("attack_anim", 0.0)
	mob.set_meta("attack_hit_done", true)
	mob.set_meta("stagger", 0.0)
	mob.set_meta("knockback", Vector3.ZERO)
	var c := CollisionShape3D.new()
	var cs := CapsuleShape3D.new()
	cs.radius = 0.38
	cs.height = 1.7
	c.shape = cs
	c.position.y = 0.85
	mob.add_child(c)
	add_child(mob)
	mobs.append(mob)

func _input(event: InputEvent) -> void:
	var vs := get_viewport().get_visible_rect().size
	if event is InputEventScreenTouch:
		if event.pressed and event.position.x < vs.x * 0.58 and event.position.y > vs.y * 0.52:
			joystick_touch = event.index
			joystick_origin = event.position
			_set_joystick(event.position)
		elif not event.pressed and event.index == joystick_touch:
			joystick_touch = -1
			move_vector = Vector2.ZERO
			joystick_knob.position = Vector2(50, 50)
	elif event is InputEventScreenDrag and event.index == joystick_touch:
		_set_joystick(event.position)
	elif event is InputEventKey:
		var v := Vector2.ZERO
		if Input.is_key_pressed(KEY_W) or Input.is_key_pressed(KEY_UP):
			v.y -= 1
		if Input.is_key_pressed(KEY_S) or Input.is_key_pressed(KEY_DOWN):
			v.y += 1
		if Input.is_key_pressed(KEY_A) or Input.is_key_pressed(KEY_LEFT):
			v.x -= 1
		if Input.is_key_pressed(KEY_D) or Input.is_key_pressed(KEY_RIGHT):
			v.x += 1
		if v.length() > 0.01:
			move_vector = v.normalized()
			joystick_knob.position = Vector2(50, 50) + move_vector * 42.0
		elif joystick_touch < 0:
			move_vector = Vector2.ZERO
			joystick_knob.position = Vector2(50, 50)

func _set_joystick(pos: Vector2) -> void:
	var delta := (pos - joystick_origin) / 68.0
	# FIXED: not inverted — screen-up = world +Z, screen-right = +X
	move_vector = Vector2(delta.x, -delta.y).limit_length(1.0)
	joystick_knob.position = Vector2(50, 50) + Vector2(delta.x, delta.y).limit_length(1.0) * 42.0

func _process(delta: float) -> void:
	hero_anim_time += delta
	attack_cd = maxf(0.0, attack_cd - delta)
	nova_cd = maxf(0.0, nova_cd - delta)
	attack_anim = maxf(0.0, attack_anim - delta)
	hurt_flash = maxf(0.0, hurt_flash - delta)
	hud.text = "ASHEN REACH 3D  |  УРОВЕНЬ %d\nЖИЗНЬ %d/100   ОПЫТ %d/100   УБИЙСТВ %d   ОСКОЛКИ %d" % [level, int(ceil(hp)), xp, kills, shards]
	var ta := 0.42 if hurt_flash > 0.0 else 0.0
	var vc := damage_vignette.color
	vc.a = lerpf(vc.a, ta, delta * 8.0)
	damage_vignette.color = vc
	camera_shake = maxf(0.0, camera_shake - delta * 3.2)
	var so := Vector3(randf_range(-camera_shake, camera_shake) * 0.5, randf_range(-camera_shake, camera_shake) * 0.3, randf_range(-camera_shake, camera_shake) * 0.5)
	camera.position = camera.position.lerp(hero.position + Vector3(0, 16.5, -16.5) + so, delta * 6.5)
	camera.look_at(hero.position + Vector3(0, 0.55, 0), Vector3.UP)
	var moving := move_vector.length() > 0.12
	var sm := 11.0 if moving else 2.2
	var stride := sin(hero_anim_time * sm) * (0.55 if moving else 0.04)
	hero_left_leg.rotation.x = stride
	hero_right_leg.rotation.x = -stride
	hero_left_arm.rotation.x = -stride * 0.35
	if attack_anim <= 0.0:
		hero_right_arm.rotation.x = stride * 0.28
	hero_visual.position.y = absf(stride) * 0.05
	if attack_anim > 0.0:
		var progress := 1.0 - attack_anim / 0.46
		if progress < 0.28:
			var w := progress / 0.28
			hero_right_arm.rotation.x = lerpf(0.0, -1.9, w)
			hero_right_arm.rotation.z = lerpf(0.0, -1.15, w)
			sword_pivot.rotation.z = lerpf(0.0, -1.25, w)
		elif progress < 0.58:
			var s := (progress - 0.28) / 0.30
			hero_right_arm.rotation.x = lerpf(-1.9, 0.65, s)
			hero_right_arm.rotation.z = lerpf(-1.15, 1.45, s)
			sword_pivot.rotation.z = lerpf(-1.25, 1.3, s)
			if not attack_hit_done and progress >= 0.40:
				attack_hit_done = true
				_spawn_slash()
				_damage_nearby(38.0, 3.4)
				camera_shake = 0.14
		else:
			var r := (progress - 0.58) / 0.42
			hero_right_arm.rotation.x = lerpf(0.65, 0.0, r)
			hero_right_arm.rotation.z = lerpf(1.45, 0.0, r)
			sword_pivot.rotation.z = lerpf(1.3, 0.0, r)
	else:
		hero_right_arm.rotation.z = lerpf(hero_right_arm.rotation.z, 0.0, delta * 12.0)
		sword_pivot.rotation.z = lerpf(sword_pivot.rotation.z, 0.0, delta * 12.0)
	if hurt_flash > 0.0:
		hero_visual.rotation.z = sin(hero_anim_time * 58.0) * 0.14
		hero_visual.scale = Vector3(1.0, 0.93 + absf(sin(hero_anim_time * 34.0)) * 0.09, 1.0)
	else:
		hero_visual.rotation.z = lerpf(hero_visual.rotation.z, 0.0, delta * 12.0)
		hero_visual.scale = hero_visual.scale.lerp(Vector3.ONE, delta * 10.0)

func _physics_process(delta: float) -> void:
	# FIXED movement — not inverted
	var direction := Vector3(move_vector.x, 0.0, move_vector.y)
	if direction.length() > 0.08:
		direction = direction.normalized()
		hero.velocity.x = direction.x * HERO_SPEED
		hero.velocity.z = direction.z * HERO_SPEED
		hero.look_at(hero.global_position + direction, Vector3.UP)
	else:
		hero.velocity.x = move_toward(hero.velocity.x, 0.0, 28.0 * delta)
		hero.velocity.z = move_toward(hero.velocity.z, 0.0, 28.0 * delta)
	hero.move_and_slide()

	for mob in mobs:
		if not is_instance_valid(mob):
			continue
		var to_hero: Vector3 = hero.global_position - mob.global_position
		to_hero.y = 0
		var anim_time: float = float(mob.get_meta("anim")) + delta * 8.0
		mob.set_meta("anim", anim_time)
		var arms: Array = mob.get_meta("arms")
		var legs: Array = mob.get_meta("legs")
		var stagger: float = maxf(0.0, float(mob.get_meta("stagger")) - delta)
		mob.set_meta("stagger", stagger)
		var separation := Vector3.ZERO
		for other in mobs:
			if other != mob and is_instance_valid(other):
				var away: Vector3 = mob.global_position - other.global_position
				away.y = 0.0
				var d := away.length()
				if d > 0.01 and d < 1.5:
					separation += away.normalized() * (1.5 - d) * 2.2
		var walking := to_hero.length() > 1.55
		var step := sin(anim_time) if walking else sin(anim_time * 0.4) * 0.04
		var prev_atk: float = float(mob.get_meta("attack_anim"))
		var atk: float = maxf(0.0, prev_atk - delta)
		mob.set_meta("attack_anim", atk)
		if prev_atk > 0.0 and atk <= 0.18 and not bool(mob.get_meta("attack_hit_done")):
			mob.set_meta("attack_hit_done", true)
			if mob.global_position.distance_to(hero.global_position) < 2.0:
				hp = maxf(0.0, hp - 6.0)
				hurt_flash = 0.32
				camera_shake = 0.22
				_spark(hero.global_position + Vector3.UP * 0.95, Color(1.0, 0.15, 0.04), 1.0)
		arms[0].rotation.x = -1.4 if atk > 0.0 else step * 0.6
		arms[1].rotation.x = -1.4 if atk > 0.0 else -step * 0.6
		legs[0].rotation.x = -step * 0.55
		legs[1].rotation.x = step * 0.55
		mob.get_meta("visual").position.y = absf(step) * 0.04
		if stagger > 0.0:
			var kb: Vector3 = mob.get_meta("knockback")
			mob.velocity.x = kb.x
			mob.velocity.z = kb.z
			mob.set_meta("knockback", kb.lerp(Vector3.ZERO, delta * 8.0))
		elif walking:
			var steer := (to_hero.normalized() + separation * 0.9)
			if steer.length() > 0.01:
				steer = steer.normalized()
			mob.velocity.x = steer.x * MOB_SPEED
			mob.velocity.z = steer.z * MOB_SPEED
			if to_hero.length() > 0.05:
				mob.look_at(mob.global_position + to_hero, Vector3.UP)
		else:
			mob.velocity = Vector3.ZERO
			var ecd: float = maxf(0.0, float(mob.get_meta("attack_cd")) - delta)
			if ecd <= 0.0:
				mob.set_meta("attack_cd", 1.25)
				mob.set_meta("attack_anim", 0.42)
				mob.set_meta("attack_hit_done", false)
			else:
				mob.set_meta("attack_cd", ecd)
		mob.move_and_slide()

	if hp <= 0.0:
		hp = 100.0
		hero.position = Vector3.ZERO
		_spark(hero.global_position + Vector3.UP, Color(0.25, 0.55, 1.0), 1.2)
		camera_shake = 0.3

func _attack() -> void:
	if attack_cd > 0.0:
		return
	attack_cd = 0.52
	attack_anim = 0.46
	attack_hit_done = false
	camera_shake = 0.03

func _nova() -> void:
	if nova_cd > 0.0:
		return
	nova_cd = 3.2
	_damage_nearby(55.0, 7.0)
	camera_shake = 0.28
	var ring := MeshInstance3D.new()
	var torus := TorusMesh.new()
	torus.inner_radius = 0.1
	torus.outer_radius = 0.28
	ring.mesh = torus
	var glow := StandardMaterial3D.new()
	glow.albedo_color = Color(0.25, 0.7, 1.0, 0.85)
	glow.emission_enabled = true
	glow.emission = Color(0.15, 0.5, 1.0)
	glow.emission_energy_multiplier = 3.0
	glow.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	ring.material_override = glow
	ring.position = hero.position + Vector3(0, 0.2, 0)
	ring.rotation.x = deg_to_rad(90)
	ring.scale = Vector3.ONE * 0.5
	fx_root.add_child(ring)
	var tw := create_tween()
	tw.set_parallel(true)
	tw.tween_property(ring, "scale", Vector3.ONE * 32.0, 0.5)
	tw.tween_property(glow, "albedo_color:a", 0.0, 0.5)
	tw.chain().tween_callback(ring.queue_free)
	var flash := OmniLight3D.new()
	flash.light_color = Color(0.35, 0.7, 1.0)
	flash.light_energy = 5.5
	flash.omni_range = 10.0
	flash.position = hero.position + Vector3.UP
	fx_root.add_child(flash)
	var lt := create_tween()
	lt.tween_property(flash, "light_energy", 0.0, 0.4)
	lt.tween_callback(flash.queue_free)

func _spawn_slash() -> void:
	for i in 3:
		var slash := MeshInstance3D.new()
		var mesh := BoxMesh.new()
		mesh.size = Vector3(2.4 - float(i) * 0.4, 0.05, 0.06)
		slash.mesh = mesh
		var mat := StandardMaterial3D.new()
		mat.albedo_color = Color(0.75, 0.92, 1.0, 0.95 - float(i) * 0.2)
		mat.emission_enabled = true
		mat.emission = Color(0.3, 0.65, 1.0)
		mat.emission_energy_multiplier = 3.5
		mat.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
		slash.material_override = mat
		slash.position = hero.global_position + Vector3(0, 1.05 + float(i) * 0.08, 0) - hero.global_basis.z * 1.0
		slash.rotation = Vector3(0, hero.rotation.y, deg_to_rad(-40.0 + float(i) * 14.0))
		slash.scale = Vector3(0.2, 1.0, 1.0)
		fx_root.add_child(slash)
		var tw := create_tween()
		tw.set_parallel(true)
		tw.tween_property(slash, "scale:x", 1.2, 0.18)
		tw.tween_property(mat, "albedo_color:a", 0.0, 0.2)
		tw.chain().tween_callback(slash.queue_free)

func _spark(at: Vector3, color: Color, size: float) -> void:
	var spark := MeshInstance3D.new()
	var mesh := SphereMesh.new()
	mesh.radius = 0.18
	mesh.height = 0.36
	spark.mesh = mesh
	var mat := StandardMaterial3D.new()
	mat.albedo_color = color
	mat.emission_enabled = true
	mat.emission = color
	mat.emission_energy_multiplier = 3.0
	mat.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	spark.material_override = mat
	spark.position = at
	spark.scale = Vector3.ONE * 0.15
	fx_root.add_child(spark)
	var tw := create_tween()
	tw.set_parallel(true)
	tw.tween_property(spark, "scale", Vector3.ONE * size, 0.2)
	tw.tween_property(mat, "albedo_color:a", 0.0, 0.22)
	tw.chain().tween_callback(spark.queue_free)

func _damage_nearby(damage: float, radius: float) -> void:
	for i in range(mobs.size() - 1, -1, -1):
		var mob := mobs[i]
		if is_instance_valid(mob) and hero.global_position.distance_to(mob.global_position) <= radius:
			var remaining: float = float(mob.get_meta("hp")) - damage
			mob.set_meta("hp", remaining)
			var push := mob.global_position - hero.global_position
			push.y = 0.0
			if push.length() > 0.01:
				mob.set_meta("knockback", push.normalized() * 7.5)
			mob.set_meta("stagger", 0.32)
			var hv: Node3D = mob.get_meta("visual")
			hv.rotation.z = 0.32
			hv.scale = Vector3(1.14, 0.86, 1.0)
			var ht := create_tween()
			ht.tween_property(hv, "rotation:z", 0.0, 0.22)
			ht.parallel().tween_property(hv, "scale", Vector3.ONE, 0.22)
			_spark(mob.global_position + Vector3(0, 1.0, 0), Color(1.0, 0.35, 0.1), 1.1)
			camera_shake = maxf(camera_shake, 0.1)
			if remaining <= 0.0:
				var dv: Node3D = mob.get_meta("visual")
				mob.set_meta("stagger", 99.0)
				for child in mob.get_children():
					if child is CollisionShape3D:
						child.set_deferred("disabled", true)
				_spark(mob.global_position + Vector3(0, 1.1, 0), Color(1.0, 0.4, 0.1), 1.6)
				var dt := create_tween()
				dt.set_parallel(true)
				dt.tween_property(dv, "scale", Vector3(0.05, 0.05, 0.05), 0.35)
				dt.tween_property(dv, "rotation:z", 1.4, 0.35)
				dt.tween_property(dv, "position:y", -0.6, 0.35)
				dt.chain().tween_callback(mob.queue_free)
				mobs.remove_at(i)
				xp += 25
				kills += 1
				shards += 1
				if xp >= 100:
					xp -= 100
					level += 1
					hp = 100.0
					_spark(hero.global_position + Vector3.UP * 1.2, Color(0.4, 0.9, 1.0), 1.8)
					camera_shake = 0.2
	while mobs.size() < MOB_COUNT:
		_spawn_mob()
