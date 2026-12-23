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
        var pillar := _box(self, "Broken ruin pillar", Vector3(cos(a) * radius, 1.15, sin(a) * radius), Vector3(1.0, 2.3, 1.0), stone_mat)
        pillar.rotation.z = deg_to_rad(float((i % 3) - 1) * 8.0)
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
    var body := MeshInstance3D.new()
    var capsule := CapsuleMesh.new()
    capsule.radius = 0.42
    capsule.height = 1.65
    body.mesh = capsule
    body.material_override = _mat(Color(0.12, 0.24, 0.32), 0.38, 0.35)
    body.position.y = 0.85
    hero.add_child(body)
    var head := MeshInstance3D.new()
    var sphere := SphereMesh.new()
    sphere.radius = 0.23
    sphere.height = 0.46
    head.mesh = sphere
    head.material_override = _mat(Color(0.68, 0.53, 0.4))
    head.position.y = 1.78
    hero.add_child(head)
    var sword := MeshInstance3D.new()
    var blade := BoxMesh.new()
    blade.size = Vector3(0.09, 0.85, 0.13)
    sword.mesh = blade
    sword.material_override = _mat(Color(0.72, 0.78, 0.83), 0.22, 0.85)
    sword.position = Vector3(0.48, 1.0, -0.12)
    sword.rotation.z = deg_to_rad(-22)
    hero.add_child(sword)
    var collider := CollisionShape3D.new()
    var shape := CapsuleShape3D.new()
    shape.radius = 0.4
    shape.height = 1.7
    collider.shape = shape
    collider.position.y = 0.85
    hero.add_child(collider)

func _build_camera() -> void:
    camera = Camera3D.new()
    camera.position = Vector3(0, 13, -13)
    camera.rotation_degrees = Vector3(-42, 0, 0)
    camera.fov = 42
    camera.current = true
    add_child(camera)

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
    hud = _make_label(root, "", Vector2(22, 18), Vector2(620, 90), 22)
    var hint := _make_label(root, "ЛЕВАЯ СТОРОНА — ДВИЖЕНИЕ     ПРАВАЯ — УДАР / МАГИЯ", Vector2(22, -52), Vector2(700, 40), 16)
    hint.set_anchors_preset(Control.PRESET_BOTTOM_LEFT)
    _add_action_button(root, "⚔  УДАР", Vector2(-178, -24), _attack)
    _add_action_button(root, "✦  ВСПЛЕСК", Vector2(-24, -24), _nova)
    joystick_pad = Control.new()
    joystick_pad.position = Vector2(24, -178)
    joystick_pad.size = Vector2(150, 150)
    joystick_pad.set_anchors_preset(Control.PRESET_BOTTOM_LEFT)
    joystick_pad.mouse_filter = Control.MOUSE_FILTER_STOP
    root.add_child(joystick_pad)
    var ring := ColorRect.new()
    ring.color = Color(0.35, 0.38, 0.4, 0.28)
    ring.size = Vector2(130, 130)
    ring.position = Vector2(10, 10)
    joystick_pad.add_child(ring)
    joystick_knob = ColorRect.new()
    joystick_knob.color = Color(0.72, 0.62, 0.43, 0.8)
    joystick_knob.size = Vector2(48, 48)
    joystick_knob.position = Vector2(51, 51)
    joystick_pad.add_child(joystick_knob)

func _add_action_button(parent: Control, title: String, offset: Vector2, callback: Callable) -> void:
    var button := Button.new()
    button.text = title
    button.size = Vector2(142, 68)
    button.position = offset
    button.set_anchors_preset(Control.PRESET_BOTTOM_RIGHT)
    button.add_theme_font_size_override("font_size", 19)
    button.add_theme_color_override("font_color", Color(1.0, 0.9, 0.72))
    button.add_theme_stylebox_override("normal", _button_style(Color(0.16, 0.14, 0.12, 0.94)))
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
    var mob := Node3D.new()
    mob.name = "Ash fiend"
    var angle := randf() * TAU
    var radius := randf_range(9.0, 20.0)
    mob.position = Vector3(cos(angle) * radius, 0, sin(angle) * radius)
    var torso := MeshInstance3D.new()
    var capsule := CapsuleMesh.new()
    capsule.radius = 0.43
    capsule.height = 1.45
    torso.mesh = capsule
    torso.material_override = _mat(Color(0.42, 0.105, 0.075))
    torso.position.y = 0.75
    mob.add_child(torso)
    var skull := MeshInstance3D.new()
    var sphere := SphereMesh.new()
    sphere.radius = 0.25
    skull.mesh = sphere
    skull.material_override = _mat(Color(0.62, 0.37, 0.26))
    skull.position.y = 1.55
    mob.add_child(skull)
    mob.set_meta("hp", 65.0)
    add_child(mob)
    mobs.append(mob)

func _unhandled_input(event: InputEvent) -> void:
    if event is InputEventScreenTouch:
        if event.pressed and event.position.x < get_viewport().size.x * 0.48:
            joystick_touch = event.index
            joystick_origin = event.position
            _set_joystick(event.position)
        elif not event.pressed and event.index == joystick_touch:
            joystick_touch = -1
            move_vector = Vector2.ZERO
            joystick_knob.position = Vector2(51, 51)
    elif event is InputEventScreenDrag and event.index == joystick_touch:
        _set_joystick(event.position)

func _set_joystick(pos: Vector2) -> void:
    var delta := (pos - joystick_origin) / 68.0
    move_vector = delta.limit_length(1.0)
    joystick_knob.position = Vector2(51, 51) + move_vector * 42.0

func _process(delta: float) -> void:
    attack_cd = maxf(0.0, attack_cd - delta)
    nova_cd = maxf(0.0, nova_cd - delta)
    _update_hud()
    camera.position = camera.position.lerp(hero.position + Vector3(0, 13, -13), delta * 5.0)
    camera.look_at(hero.position + Vector3(0, 0.7, 0))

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
        if to_hero.length() > 1.35:
            mob.position += to_hero.normalized() * 1.8 * delta
            mob.look_at(mob.global_position + to_hero, Vector3.UP)
        elif randf() < delta * 0.9:
            hp = maxf(0.0, hp - 4.0)
    if hp <= 0:
        hp = 100
        hero.position = Vector3.ZERO

func _attack() -> void:
    if attack_cd > 0:
        return
    attack_cd = 0.42
    _damage_nearby(34.0, 3.2)

func _nova() -> void:
    if nova_cd > 0:
        return
    nova_cd = 3.5
    _damage_nearby(52.0, 6.5)
    var flash := OmniLight3D.new()
    flash.light_color = Color(0.3, 0.65, 1.0)
    flash.light_energy = 4.0
    flash.omni_range = 7.0
    flash.position = hero.position + Vector3.UP
    add_child(flash)
    var tween := create_tween()
    tween.tween_property(flash, "light_energy", 0.0, 0.35)
    tween.tween_callback(flash.queue_free)

func _damage_nearby(damage: float, radius: float) -> void:
    for i in range(mobs.size() - 1, -1, -1):
        var mob := mobs[i]
        if is_instance_valid(mob) and hero.global_position.distance_to(mob.global_position) <= radius:
            var remaining: float = float(mob.get_meta("hp")) - damage
            mob.set_meta("hp", remaining)
            if remaining <= 0:
                mob.queue_free()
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
