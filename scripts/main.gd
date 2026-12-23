extends Node3D
## Bootstrap: loads polished game logic from base64 parts
func _ready() -> void:
	var b64 := ""
	var i := 0
	while true:
		var path := "res://scripts/parts/part_%d.b64" % i
		if not FileAccess.file_exists(path):
			break
		var f := FileAccess.open(path, FileAccess.READ)
		b64 += f.get_as_text()
		f.close()
		i += 1
	if b64.is_empty():
		push_error("AshenReach: missing game payload parts")
		return
	var src := Marshalls.base64_to_utf8(b64)
	var gds := GDScript.new()
	gds.source_code = src
	var err := gds.reload()
	if err != OK:
		push_error("AshenReach: failed to compile game logic: %s" % error_string(err))
		return
	# Replace this node's script with the full game and re-run ready
	set_script(gds)
	# New script's _ready is not auto-called after set_script; invoke it.
	if has_method("_ready"):
		call_deferred("_ready")
