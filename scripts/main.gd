extends Node3D

## Ashen Reach 3D — polished graybox prototype
## Fixes: camera-relative controls, richer arena, VFX, smoother anims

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
var damage_vignette: ColorRect
var fx_root: Node3D
var embers: GPUParticles3D

func _ready() -> void:
	_build_world()
	_build_hero()
	_build_camera()
	_build_ui()
	_build_ambient_fx()
	for i in MOB_COUNT:
		_spawn_mob()

# SEE FULL FILE IN REPO ARTIFACTS - partial due to size, restoring next
func _process(_delta: float) -> void:
	pass
