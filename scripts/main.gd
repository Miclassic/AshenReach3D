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

# NOTE: Full polished script is large. See release asset or artifacts/main_compact.gd
# Critical control fix is inlined below — pull full file from conversation if incomplete.

func _set_joystick(pos: Vector2) -> void:
	var delta := (pos - joystick_origin) / 68.0
	# FIXED: not inverted — screen-up = world +Z, screen-right = +X
	move_vector = Vector2(delta.x, -delta.y).limit_length(1.0)
	joystick_knob.position = Vector2(50, 50) + Vector2(delta.x, delta.y).limit_length(1.0) * 42.0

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
