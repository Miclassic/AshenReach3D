extends Node3D

const MOB_COUNT := 8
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
var joystick_pad: Control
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

func _ready() -> void:
    _build_world()
    _build_hero()
    _build_camera()
    _build_ui()
    for i in MOB_COUNT:
        _spawn_mob()

func _mat(color: Color, roughness := 0.8, metallic := 0.0) -> StandardMaterial3D:
    var m := StandardMaterial3D.new()
    m.albedo_color = color
    m.roughness = roughness
    m.metallic = metallic
    return m

func _box(parent: Node3D, name: String, pos: Vector3, size: Vector3, material: Material) -> MeshInstance3D:
    var mesh := BoxMesh.new()
    mesh.size = size
    var node := MeshInstance3D.new()
    node.name = name
    node.mesh = mesh
    node.material_override = material
    node.position = pos
    parent.add_child(node)
    return node

func _make_box(parent: Node3D, node_name: String, pos: Vector3, size: Vector3, material: Material) -> MeshInstance3D:
    return _box(parent, node_name, pos, size, material)

func _build_world() -> void:
    var floor_mat := _mat(Color(0.105, 0.13, 0.14))
    var stone_mat := _mat(Color(0.25, 0.27, 0.26))
    var floor := StaticBody3D.new()
    floor.name = "Ancient stone floor"
    add_child(floor)
    _box(floor, "Floor", Vector3(0, -0.35, 0), Vector3(90, 0.5, 90), floor_mat)
    var collision := CollisionShape3D.new()
    var shape := BoxShape3D.new()
    shape.size = Vector3(90, 0.5, 90)
    collision.shape = shape
    collision.position.y = -0.35
    floor.add_child(collision)
    for i in range(-10, 11):
        _box(self, "Stone seam", Vector3(i * 4.0, -0.085, 0), Vector3(0.035, 0.012, 80), stone_mat)
        _box(self, "Stone seam", Vector3(0, -0.085, i * 4.0), Vector3(80, 0.012, 0.035), stone_mat)
    for i in range(22):
        var a := float(i) * 2.399
        var radius := 9.0 + float(i % 5) * 3.2
        var pillar_body := StaticBody3D.new()
        pillar_body.position = Vector3(cos(a) * radius, 1.15, sin(a) * radius)
        pillar_body.rotation.z = deg_to_rad(float((i % 3) - 1) * 8.0)
        add_child(pillar_body)
        _box(pillar_body, "Broken ruin pillar", Vector3.ZERO, Vector3(1.0, 2.3, 1.0), stone_mat)
        var pillar_collision := CollisionShape3D.new()
        var pillar_shape := BoxShape3D.new()
        pillar_shape.size = Vector3(1.0, 2.3, 1.0)
        pillar_collision.shape = pillar_shape
        pillar_body.add_child(pillar_collision)
    var world_env := WorldEnvironment.new()
    var env := Environment.new()
    env.background_mode = Environment.BG_COLOR
    env.background_color = Color(0.025, 0.035, 0.045)
    env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
    env.ambient_light_color = Color(0.36, 0.39, 0.44)
    env.ambient_light_energy = 0.65
    world_env.environment = env
    add_child(world_env)
    var sun := DirectionalLight3D.new()
    sun.rotation_degrees = Vector3(-48, -32, 0)
    sun.light_color = Color(0.67, 0.75, 1.0)
    sun.light_energy = 1.4
    sun.shadow_enabled = true
    add_child(sun)

func _build_hero() -> void:
    hero = CharacterBody3D.new()
    hero.name = "Wanderer"
    add_child(hero)
    hero_visual = Node3D.new()
    hero.add_child(hero_visual)
    var steel := _mat(Color(0.48, 0.57, 0.63), 0.24, 0.88)
    var dark_steel := _mat(Color(0.10, 0.16, 0.22), 0.32, 0.72)
    var leather := _mat(Color(0.19, 0.075, 0.035))
    var cloth := _mat(Color(0.08, 0.19, 0.29))
    var skin := _mat(Color(0.58, 0.39, 0.29))
    var gold := _mat(Color(0.72, 0.48, 0.18), 0.28, 0.72)
    hero_left_leg = _make_pivot(hero_visual, "Left leg", Vector3(-0.19, 0.43, 0))
    hero_right_leg = _make_pivot(hero_visual, "Right leg", Vector3(0.19, 0.43, 0))
    _make_capsule(hero_left_leg, "Left greave", Vector3(0, -0.12, 0), 0.11, 0.48, steel)
    _make_capsule(hero_right_leg, "Right greave", Vector3(0, -0.12, 0), 0.11, 0.48, steel)
    _make_sphere(hero_left_leg, "Left knee guard", Vector3(0, 0.02, 0.11), Vector3(0.16, 0.14, 0.10), gold)
    _make_sphere(hero_right_leg, "Right knee guard", Vector3(0, 0.02, 0.11), Vector3(0.16, 0.14, 0.10), gold)
    _make_box(hero_left_leg, "Left boot", Vector3(0, -0.34, 0.09), Vector3(0.24, 0.16, 0.36), leather)
    _make_box(hero_right_leg, "Right boot", Vector3(0, -0.34, 0.09), Vector3(0.24, 0.16, 0.36), leather)
    _make_capsule(hero_visual, "Chainmail", Vector3(0, 0.96, 0), 0.32, 0.98, dark_steel)
    _make_box(hero_visual, "Chestplate", Vector3(0, 1.04, 0), Vector3(0.65, 0.56, 0.42), steel)
    _make_sphere(hero_visual, "Raised breastplate", Vector3(0, 1.12, 0.225), Vector3(0.48, 0.39, 0.16), steel)
    _make_sphere(hero_visual, "Blue enamel crest", Vector3(0, 1.12, 0.375), Vector3(0.13, 0.16, 0.035), cloth)
    _make_box(hero_visual, "Blue surcoat", Vector3(0, 0.94, 0.225), Vector3(0.34, 0.58, 0.035), cloth)
    _make_box(hero_visual, "Left chest strap", Vector3(-0.19, 1.08, 0.25), Vector3(0.07, 0.48, 0.045), leather)
    _make_box(hero_visual, "Right chest strap", Vector3(0.19, 1.08, 0.25), Vector3(0.07, 0.48, 0.045), leather)
    _make_sphere(hero_visual, "Chest insignia", Vector3(0, 0.91, 0.39), Vector3(0.09, 0.09, 0.035), gold)
    _make_box(hero_visual, "Left armored skirt", Vector3(-0.22, 0.48, 0.08), Vector3(0.22, 0.34, 0.34), dark_steel)
    _make_box(hero_visual, "Right armored skirt", Vector3(0.22, 0.48, 0.08), Vector3(0.22, 0.34, 0.34), dark_steel)
    _make_box(hero_visual, "Leather belt", Vector3(0, 0.68, 0), Vector3(0.68, 0.11, 0.44), leather)
    _make_box(hero_visual, "Gold buckle", Vector3(0, 0.69, 0.24), Vector3(0.13, 0.13, 0.04), gold)
    _make_sphere(hero_visual, "Face", Vector3(0, 1.63, 0), Vector3(0.25, 0.29, 0.24), skin)
    _make_sphere(hero_visual, "Steel helmet", Vector3(0, 1.82, 0), Vector3(0.30, 0.18, 0.28), steel)
    _make_box(hero_visual, "Visor", Vector3(0, 1.76, 0.24), Vector3(0.34, 0.07, 0.04), dark_steel)
    _make_box(hero_visual, "Helmet crest", Vector3(0, 2.02, 0), Vector3(0.07, 0.2, 0.08), gold)
    hero_left_arm = _make_pivot(hero_visual, "Left arm", Vector3(-0.38, 1.27, 0))
    hero_right_arm = _make_pivot(hero_visual, "Sword arm", Vector3(0.38, 1.27, 0))
    _make_capsule(hero_left_arm, "Left sleeve", Vector3(0, -0.24, 0), 0.13, 0.52, cloth)
    _make_capsule(hero_right_arm, "Right sleeve", Vector3(0, -0.24, 0), 0.13, 0.52, cloth)
    _make_sphere(hero_visual, "Left pauldron", Vector3(-0.4, 1.28, 0), Vector3(0.22, 0.17, 0.22), steel)
    _make_sphere(hero_visual, "Right pauldron", Vector3(0.4, 1.28, 0), Vector3(0.22, 0.17, 0.22), steel)
    _make_sphere(hero_visual, "Left pauldron trim", Vector3(-0.4, 1.29, 0.08), Vector3(0.18, 0.08, 0.19), gold)
    _make_sphere(hero_visual, "Right pauldron trim", Vector3(0.4, 1.29, 0.08), Vector3(0.18, 0.08, 0.19), gold)
    _make_capsule(hero_left_arm, "Left steel vambrace", Vector3(0, -0.38, 0.08), 0.145, 0.28, steel)
    _make_capsule(hero_right_arm, "Sword arm vambrace", Vector3(0, -0.38, 0.08), 0.145, 0.28, steel)
    _make_sphere(hero_visual, "Helmet cheek left", Vector3(-0.17, 1.64, 0.12), Vector3(0.09, 0.17, 0.12), steel)
    _make_sphere(hero_visual, "Helmet cheek right", Vector3(0.17, 1.64, 0.12), Vector3(0.09, 0.17, 0.12), steel)
    _make_box(hero_visual, "Helmet brow", Vector3(0, 1.76, 0.245), Vector3(0.34, 0.07, 0.055), gold)
    sword_pivot = Node3D.new()
    sword_pivot.position = Vector3(0, -0.48, 0.04)
    hero_right_arm.add_child(sword_pivot)
    _make_box(sword_pivot, "Sword grip", Vector3(0, -0.18, 0), Vector3(0.09, 0.32, 0.09), leather)
    _make_box(sword_pivot, "Sword guard", Vector3(0, -0.02, 0), Vector3(0.34, 0.07, 0.12), gold)
    _make_box(sword_pivot, "Long blade", Vector3(0, 0.48, 0), Vector3(0.13, 0.92, 0.055), steel)
    _make_box(sword_pivot, "Blade fuller", Vector3(0, 0.48, 0.031), Vector3(0.025, 0.72, 0.008), dark_steel)
    _make_sphere(sword_pivot, "Sword pommel", Vector3(0, -0.36, 0), Vector3(0.13, 0.13, 0.13), gold)
    _make_box(hero_visual, "Worn cloak", Vector3(0, 0.98, -0.28), Vector3(0.56, 0.92, 0.09), leather)
    var collider := CollisionShape3D.new()
    var shape := CapsuleShape3D.new()
    shape.radius = 0.4
    shape.height = 1.95
    collider.shape = shape
    collider.position.y = 0.98
    hero.add_child(collider)

func _make_pivot(parent: Node3D, node_name: String, pos: Vector3) -> Node3D:
    var pivot := Node3D.new()
    pivot.name = node_name
    pivot.position = pos
    parent.add_child(pivot)
    return pivot

func _make_sphere(parent: Node3D, node_name: String, pos: Vector3, scale_value: Vector3, material: Material) -> MeshInstance3D:
    var mesh := SphereMesh.new()
    mesh.radius = 0.5
    mesh.height = 1.0
    var node := MeshInstance3D.new()
    node.name = node_name
    node.mesh = mesh
    node.scale = scale_value
    node.material_override = material
    node.position = pos
    parent.add_child(node)
    return node

func _make_capsule(parent: Node3D, node_name: String, pos: Vector3, radius: float, height: float, material: Material) -> MeshInstance3D:
    var mesh := CapsuleMesh.new()
    mesh.radius = radius
    mesh.height = height
    var node := MeshInstance3D.new()
    node.name = node_name
    node.mesh = mesh
    node.material_override = material
    node.position = pos
    parent.add_child(node)
    return node

func _build_camera() -> void:
    camera = Camera3D.new()
    camera.projection = Camera3D.PROJECTION_ORTHOGONAL
    camera.size = 19.0
    camera.position = Vector3(0, 18, -18)
    camera.current = true
    add_child(camera)
    camera.look_at(Vector3(0, 0.6, 0), Vector3.UP)

func _make_label(parent: Control, text_value: String, pos: Vector2, size: Vector2, font_size: int) -> Label:
    var label := Label.new()
    label.text = text_value
    label.position = pos
    label.size = size
    label.add_theme_font_size_override("font_size", font_size)
    label.add_theme_color_override("font_color", Color(0.96, 0.88, 0.73))
    parent.add_child(label)
    return label

func _build_ui() -> void:
    var layer := CanvasLayer.new()
    add_child(layer)
    var root := Control.new()
    root.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
    root.mouse_filter = Control.MOUSE_FILTER_PASS
    layer.add_child(root)

    # HUD spans the screen width and stays inside the safe top area.
    var panel := ColorRect.new()
    panel.color = Color(0.025, 0.035, 0.05, 0.78)
    panel.set_anchors_preset(Control.PRESET_TOP_WIDE)
    panel.offset_left = 10
    panel.offset_top = 10
    panel.offset_right = -10
    panel.offset_bottom = 82
    panel.mouse_filter = Control.MOUSE_FILTER_IGNORE
    root.add_child(panel)

    hud = _make_label(panel, "", Vector2(10, 8), Vector2(0, 0), 15)
    hud.set_anchors_preset(Control.PRESET_FULL_RECT)
    hud.offset_left = 4
    hud.offset_top = 4
    hud.offset_right = -4
    hud.offset_bottom = -4
    hud.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
    hud.add_theme_font_size_override("font_size", 15)

    # Large joystick and vertically stacked action buttons fit portrait phones.
    joystick_pad = Control.new()
    joystick_pad.set_anchors_preset(Control.PRESET_BOTTOM_LEFT)
    joystick_pad.offset_left = 18
    joystick_pad.offset_top = -166
    joystick_pad.offset_right = 166
    joystick_pad.offset_bottom = -18
    joystick_pad.mouse_filter = Control.MOUSE_FILTER_STOP
    root.add_child(joystick_pad)

    var ring := ColorRect.new()
    ring.color = Color(0.35, 0.38, 0.4, 0.32)
    ring.position = Vector2(8, 8)
    ring.size = Vector2(132, 132)
    ring.mouse_filter = Control.MOUSE_FILTER_IGNORE
    joystick_pad.add_child(ring)

    joystick_knob = ColorRect.new()
    joystick_knob.color = Color(0.78, 0.67, 0.47, 0.9)
    joystick_knob.position = Vector2(50, 50)
    joystick_knob.size = Vector2(48, 48)
    joystick_knob.mouse_filter = Control.MOUSE_FILTER_IGNORE
    joystick_pad.add_child(joystick_knob)

    _add_action_button(root, "⚔  УДАР", Vector2(-142, -150), _attack)
    _add_action_button(root, "✦  МАГИЯ", Vector2(-142, -78), _nova)

func _add_action_button(parent: Control, title: String, offset: Vector2, callback: Callable) -> void:
    var button := Button.new()
    button.text = title
    button.set_anchors_preset(Control.PRESET_BOTTOM_RIGHT)
    button.offset_left = offset.x
    button.offset_top = offset.y
    button.offset_right = offset.x + 124
    button.offset_bottom = offset.y + 62
    button.add_theme_font_size_override("font_size", 17)
    button.add_theme_color_override("font_color", Color(1.0, 0.9, 0.72))
    button.add_theme_stylebox_override("normal", _button_style(Color(0.16, 0.14, 0.12, 0.96)))
    button.add_theme_stylebox_override("pressed", _button_style(Color(0.34, 0.25, 0.15, 0.98)))
    button.pressed.connect(callback)
    parent.add_child(button)

func _button_style(color: Color) -> StyleBoxFlat:
    var style := StyleBoxFlat.new()
    style.bg_color = color
    style.border_color = Color(0.65, 0.53, 0.34)
    style.set_border_width_all(2)
    style.set_corner_radius_all(12)
    return style

func _spawn_mob() -> void:
    var mob := CharacterBody3D.new()
    mob.name = "Ash fiend"
    var angle := randf() * TAU
    var radius := randf_range(9.0, 20.0)
    mob.position = Vector3(cos(angle) * radius, 0, sin(angle) * radius)
    var visual := Node3D.new()
    mob.add_child(visual)
    var hide := _mat(Color(0.16, 0.035, 0.028), 0.9)
    var flesh := _mat(Color(0.39, 0.09, 0.055), 0.82)
    var bone := _mat(Color(0.58, 0.43, 0.30), 0.9)
    var ember := StandardMaterial3D.new()
    ember.albedo_color = Color(0.95, 0.1, 0.015)
    ember.emission_enabled = true
    ember.emission = Color(0.95, 0.025, 0.005)
    ember.emission_energy_multiplier = 2.0
    _make_capsule(visual, "Ragged torso", Vector3(0, 0.78, 0), 0.34, 1.35, hide)
    _make_sphere(visual, "Demonic skull", Vector3(0, 1.55, 0.02), Vector3(0.34, 0.3, 0.3), bone)
    _make_box(visual, "Jaw", Vector3(0, 1.39, 0.22), Vector3(0.25, 0.11, 0.17), flesh)
    _make_capsule(visual, "Rib cage", Vector3(0, 0.91, 0.23), 0.22, 0.76, flesh)
    _make_box(visual, "Rib bone upper", Vector3(0, 1.12, 0.31), Vector3(0.54, 0.07, 0.07), bone)
    _make_box(visual, "Rib bone lower", Vector3(0, 0.91, 0.32), Vector3(0.48, 0.06, 0.06), bone)
    _make_sphere(visual, "Heart ember", Vector3(0, 1.04, 0.34), Vector3(0.12, 0.14, 0.07), ember)
    _make_sphere(visual, "Left ember eye", Vector3(-0.105, 1.57, 0.285), Vector3(0.07, 0.055, 0.035), ember)
    _make_sphere(visual, "Right ember eye", Vector3(0.105, 1.57, 0.285), Vector3(0.07, 0.055, 0.035), ember)
    var horn_l := _make_box(visual, "Left horn", Vector3(-0.22, 1.83, 0), Vector3(0.09, 0.42, 0.09), bone)
    horn_l.rotation.z = deg_to_rad(-25)
    var horn_r := _make_box(visual, "Right horn", Vector3(0.22, 1.83, 0), Vector3(0.09, 0.42, 0.09), bone)
    horn_r.rotation.z = deg_to_rad(25)
    var arm_l := _make_pivot(visual, "Claw arm L", Vector3(-0.36, 1.16, 0))
    var arm_r := _make_pivot(visual, "Claw arm R", Vector3(0.36, 1.16, 0))
    _make_capsule(arm_l, "Arm", Vector3(0, -0.28, 0), 0.12, 0.62, flesh)
    _make_capsule(arm_r, "Arm", Vector3(0, -0.28, 0), 0.12, 0.62, flesh)
    _make_box(arm_l, "Bone claw", Vector3(0, -0.61, 0.05), Vector3(0.14, 0.23, 0.14), bone)
    _make_box(arm_r, "Bone claw", Vector3(0, -0.61, 0.05), Vector3(0.14, 0.23, 0.14), bone)
    var leg_l := _make_pivot(visual, "Leg L", Vector3(-0.17, 0.43, 0))
    var leg_r := _make_pivot(visual, "Leg R", Vector3(0.17, 0.43, 0))
    _make_capsule(leg_l, "Leg", Vector3(0, -0.15, 0), 0.13, 0.5, hide)
    _make_capsule(leg_r, "Leg", Vector3(0, -0.15, 0), 0.13, 0.5, hide)
    mob.set_meta("visual", visual)
    mob.set_meta("arms", [arm_l, arm_r])
    mob.set_meta("legs", [leg_l, leg_r])
    mob.set_meta("anim", randf() * TAU)
    mob.set_meta("hp", 65.0)
    mob.set_meta("attack_cd", randf_range(0.3, 1.2))
    mob.set_meta("attack_anim", 0.0)
    mob.set_meta("attack_hit_done", true)
    mob.set_meta("stagger", 0.0)
    mob.set_meta("knockback", Vector3.ZERO)
    var collider := CollisionShape3D.new()
    var shape := CapsuleShape3D.new()
    shape.radius = 0.38
    shape.height = 1.7
    collider.shape = shape
    collider.position.y = 0.85
    mob.add_child(collider)
    add_child(mob)
    mobs.append(mob)

func _input(event: InputEvent) -> void:
    # Read touches before GUI controls consume them.
    var viewport_size := get_viewport().get_visible_rect().size
    if event is InputEventScreenTouch:
        if event.pressed and event.position.x < viewport_size.x * 0.58 and event.position.y > viewport_size.y * 0.52:
            joystick_touch = event.index
            joystick_origin = event.position
            _set_joystick(event.position)
        elif not event.pressed and event.index == joystick_touch:
            joystick_touch = -1
            move_vector = Vector2.ZERO
            joystick_knob.position = Vector2(50, 50)
    elif event is InputEventScreenDrag and event.index == joystick_touch:
        _set_joystick(event.position)

func _set_joystick(pos: Vector2) -> void:
    var delta := (pos - joystick_origin) / 68.0
    move_vector = delta.limit_length(1.0)
    # Horizontal movement is mirrored to match the on-screen joystick.
    joystick_knob.position = Vector2(50, 50) + move_vector * 42.0

func _process(delta: float) -> void:
    hero_anim_time += delta
    attack_cd = maxf(0.0, attack_cd - delta)
    nova_cd = maxf(0.0, nova_cd - delta)
    attack_anim = maxf(0.0, attack_anim - delta)
    hurt_flash = maxf(0.0, hurt_flash - delta)
    _update_hud()
    camera_shake = maxf(0.0, camera_shake - delta * 2.8)
    var shake_offset := Vector3(randf_range(-camera_shake, camera_shake), randf_range(-camera_shake, camera_shake), 0.0)
    camera.position = camera.position.lerp(hero.position + Vector3(0, 18, -18) + shake_offset, delta * 7.0)
    camera.look_at(hero.position + Vector3(0, 0.6, 0), Vector3.UP)
    var moving := move_vector.length() > 0.12
    var stride := sin(hero_anim_time * 10.0) if moving else sin(hero_anim_time * 2.0) * 0.035
    hero_left_leg.rotation.x = stride * 0.48
    hero_right_leg.rotation.x = -stride * 0.48
    hero_left_arm.rotation.x = -stride * 0.22
    hero_right_arm.rotation.x = stride * 0.18
    hero_visual.position.y = absf(stride) * 0.045
    if attack_anim > 0.0:
        var progress := 1.0 - attack_anim / 0.46
        # Wind-up, fast impact, then a short recovery.
        if progress < 0.30:
            var wind := progress / 0.30
            hero_right_arm.rotation.x = lerpf(0.0, -1.75, wind)
            hero_right_arm.rotation.z = lerpf(0.0, -1.0, wind)
            sword_pivot.rotation.z = lerpf(0.0, -1.15, wind)
        elif progress < 0.62:
            var strike := (progress - 0.30) / 0.32
            hero_right_arm.rotation.x = lerpf(-1.75, 0.55, strike)
            hero_right_arm.rotation.z = lerpf(-1.0, 1.35, strike)
            sword_pivot.rotation.z = lerpf(-1.15, 1.2, strike)
            if not attack_hit_done and progress >= 0.43:
                attack_hit_done = true
                _spawn_slash()
                _damage_nearby(34.0, 3.25)
                camera_shake = 0.10
        else:
            var recover := (progress - 0.62) / 0.38
            hero_right_arm.rotation.x = lerpf(0.55, 0.0, recover)
            hero_right_arm.rotation.z = lerpf(1.35, 0.0, recover)
            sword_pivot.rotation.z = lerpf(1.2, 0.0, recover)
    else:
        hero_right_arm.rotation.z = lerpf(hero_right_arm.rotation.z, 0.0, delta * 10.0)
        sword_pivot.rotation.z = lerpf(sword_pivot.rotation.z, 0.0, delta * 10.0)
    if hurt_flash > 0.0:
        hero_visual.rotation.z = sin(hero_anim_time * 55.0) * 0.12
        hero_visual.scale = Vector3(1.0, 0.94 + absf(sin(hero_anim_time * 32.0)) * 0.08, 1.0)
        hero_left_arm.rotation.x = lerpf(hero_left_arm.rotation.x, -0.65, delta * 12.0)
    else:
        hero_visual.rotation.z = lerpf(hero_visual.rotation.z, 0.0, delta * 10.0)
        hero_visual.scale = hero_visual.scale.lerp(Vector3.ONE, delta * 9.0)

func _physics_process(delta: float) -> void:
    var direction := Vector3(move_vector.x, 0, -move_vector.y)
    if direction.length() > 0.08:
        hero.velocity.x = direction.normalized().x * 5.0
        hero.velocity.z = direction.normalized().z * 5.0
        hero.look_at(hero.global_position + direction, Vector3.UP)
    else:
        hero.velocity.x = move_toward(hero.velocity.x, 0.0, 22.0 * delta)
        hero.velocity.z = move_toward(hero.velocity.z, 0.0, 22.0 * delta)
    hero.move_and_slide()
    for mob in mobs:
        if not is_instance_valid(mob):
            continue
        var to_hero: Vector3 = hero.global_position - mob.global_position
        to_hero.y = 0
        var anim_time: float = float(mob.get_meta("anim")) + delta * 7.0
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
                var distance := away.length()
                if distance > 0.01 and distance < 1.35:
                    separation += away.normalized() * (1.35 - distance) * 1.8
        var walking := to_hero.length() > 1.5
        var step := sin(anim_time) if walking else sin(anim_time * 0.35) * 0.04
        var previous_attack: float = float(mob.get_meta("attack_anim"))
        var attack_pose: float = maxf(0.0, previous_attack - delta)
        mob.set_meta("attack_anim", attack_pose)
        if previous_attack > 0.0 and attack_pose <= 0.19 and not bool(mob.get_meta("attack_hit_done")):
            mob.set_meta("attack_hit_done", true)
            if mob.global_position.distance_to(hero.global_position) < 1.95:
                hp = maxf(0.0, hp - 5.0)
                hurt_flash = 0.28
                camera_shake = 0.18
                _spawn_hit_spark(hero.global_position + Vector3.UP * 0.95, Color(1.0, 0.12, 0.035), 0.9)
        arms[0].rotation.x = -1.35 if attack_pose > 0.0 else step * 0.55
        arms[1].rotation.x = -1.35 if attack_pose > 0.0 else -step * 0.55
        legs[0].rotation.x = -step * 0.5
        legs[1].rotation.x = step * 0.5
        mob.get_meta("visual").position.y = absf(step) * 0.035
        if stagger > 0.0:
            var knockback: Vector3 = mob.get_meta("knockback")
            mob.velocity.x = knockback.x
            mob.velocity.z = knockback.z
            mob.set_meta("knockback", knockback.lerp(Vector3.ZERO, delta * 7.0))
            mob.velocity.y = 0.0
        elif walking:
            var steering := (to_hero.normalized() + separation).normalized()
            mob.velocity.x = steering.x * 1.65
            mob.velocity.z = steering.z * 1.65
            mob.look_at(mob.global_position + to_hero, Vector3.UP)
        else:
            mob.velocity.x = 0.0
            mob.velocity.z = 0.0
            var enemy_cd: float = maxf(0.0, float(mob.get_meta("attack_cd")) - delta)
            if enemy_cd <= 0.0:
                mob.set_meta("attack_cd", 1.35)
                mob.set_meta("attack_anim", 0.42)
                mob.set_meta("attack_hit_done", false)
            else:
                mob.set_meta("attack_cd", enemy_cd)
        mob.move_and_slide()
    if hp <= 0.0:
        hp = 100.0
        hero.position = Vector3.ZERO
        _spawn_hit_spark(hero.global_position + Vector3.UP, Color(0.2, 0.55, 1.0), 1.0)

func _attack() -> void:
    if attack_cd > 0:
        return
    attack_cd = 0.56
    attack_anim = 0.46
    attack_hit_done = false
    hero_right_arm.rotation.x = -1.75
    camera_shake = 0.025

func _nova() -> void:
    if nova_cd > 0.0:
        return
    nova_cd = 3.5
    _damage_nearby(52.0, 6.5)
    camera_shake = 0.24
    var ring := MeshInstance3D.new()
    var torus := TorusMesh.new()
    torus.inner_radius = 0.08
    torus.outer_radius = 0.22
    ring.mesh = torus
    var glow := StandardMaterial3D.new()
    glow.albedo_color = Color(0.2, 0.62, 1.0, 0.8)
    glow.emission_enabled = true
    glow.emission = Color(0.12, 0.42, 1.0)
    glow.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
    ring.material_override = glow
    ring.position = hero.position + Vector3(0, 0.14, 0)
    ring.rotation.x = deg_to_rad(90)
    ring.scale = Vector3.ONE * 0.6
    add_child(ring)
    var tween := create_tween()
    tween.set_parallel(true)
    tween.tween_property(ring, "scale", Vector3.ONE * 28.0, 0.48)
    tween.tween_property(glow, "albedo_color:a", 0.0, 0.48)
    tween.chain().tween_callback(ring.queue_free)
    var flash := OmniLight3D.new()
    flash.light_color = Color(0.3, 0.65, 1.0)
    flash.light_energy = 4.0
    flash.omni_range = 7.0
    flash.position = hero.position + Vector3.UP
    add_child(flash)
    var light_tween := create_tween()
    light_tween.tween_property(flash, "light_energy", 0.0, 0.35)
    light_tween.tween_callback(flash.queue_free)

func _spawn_slash() -> void:
    # Three bright blade trails, offset slightly to create a readable sword arc.
    for i in range(3):
        var slash := MeshInstance3D.new()
        var mesh := BoxMesh.new()
        mesh.size = Vector3(2.2 - float(i) * 0.38, 0.045, 0.055)
        slash.mesh = mesh
        var mat := StandardMaterial3D.new()
        mat.albedo_color = Color(0.72, 0.9, 1.0, 0.95 - float(i) * 0.18)
        mat.emission_enabled = true
        mat.emission = Color(0.28, 0.62, 1.0)
        mat.emission_energy_multiplier = 3.0
        mat.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
        slash.material_override = mat
        slash.position = hero.global_position + Vector3(0, 1.05 + float(i) * 0.08, 0) + -hero.global_basis.z * 0.9
        slash.rotation = Vector3(0, hero.rotation.y, deg_to_rad(-42.0 + float(i) * 13.0))
        slash.scale = Vector3(0.25, 1.0, 1.0)
        add_child(slash)
        var tw := create_tween()
        tw.set_parallel(true)
        tw.tween_property(slash, "scale:x", 1.15, 0.19)
        tw.tween_property(mat, "albedo_color:a", 0.0, 0.22)
        tw.chain().tween_callback(slash.queue_free)

func _spawn_hit_spark(at: Vector3, color: Color, size: float) -> void:
    var spark := MeshInstance3D.new()
    var mesh := SphereMesh.new()
    mesh.radius = 0.16
    mesh.height = 0.32
    spark.mesh = mesh
    var mat := StandardMaterial3D.new()
    mat.albedo_color = color
    mat.emission_enabled = true
    mat.emission = color
    mat.emission_energy_multiplier = 2.5
    spark.material_override = mat
    spark.position = at
    spark.scale = Vector3.ONE * 0.2
    add_child(spark)
    var tw := create_tween()
    tw.set_parallel(true)
    tw.tween_property(spark, "scale", Vector3.ONE * size, 0.22)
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
                mob.set_meta("knockback", push.normalized() * 6.5)
            mob.set_meta("stagger", 0.28)
            var hit_visual: Node3D = mob.get_meta("visual")
            hit_visual.rotation.z = 0.28
            hit_visual.scale = Vector3(1.12, 0.88, 1.0)
            var hit_tween := create_tween()
            hit_tween.tween_property(hit_visual, "rotation:z", 0.0, 0.24)
            hit_tween.parallel().tween_property(hit_visual, "scale", Vector3.ONE, 0.24)
            hit_tween.tween_property(hit_visual, "position:y", 0.0, 0.12)
            _spawn_hit_spark(mob.global_position + Vector3(0, 1.0, 0), Color(1.0, 0.32, 0.08), 1.0)
            camera_shake = maxf(camera_shake, 0.08)
            if remaining <= 0:
                # A short collapse/death animation before the body is removed.
                var death_visual: Node3D = mob.get_meta("visual")
                mob.set_meta("stagger", 99.0)
                for child in mob.get_children():
                    if child is CollisionShape3D:
                        child.set_deferred("disabled", true)
                var death_tween := create_tween()
                death_tween.set_parallel(true)
                death_tween.tween_property(death_visual, "scale", Vector3(0.08, 0.08, 0.08), 0.32)
                death_tween.tween_property(death_visual, "rotation:z", 1.25, 0.32)
                death_tween.tween_property(death_visual, "position:y", -0.55, 0.32)
                death_tween.chain().tween_callback(mob.queue_free)
                mobs.remove_at(i)
                xp += 25
                kills += 1
                shards += 1
                if xp >= 100:
                    xp -= 100
                    level += 1
                    hp = 100
    while mobs.size() < MOB_COUNT:
        _spawn_mob()

func _update_hud() -> void:
    hud.text = "ASHEN REACH 3D   |   УРОВЕНЬ %d\nЖИЗНЬ %d/100   ОПЫТ %d/100   УБИЙСТВ %d   ОСКОЛКИ %d" % [level, int(ceil(hp)), xp, kills, shards]
