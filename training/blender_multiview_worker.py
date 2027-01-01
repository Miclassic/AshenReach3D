#!/usr/bin/env python3
"""Blender background script: render multi-view RGB and silhouette masks for one GLB."""
import argparse
import json
import math
import sys
from pathlib import Path

import bpy
from mathutils import Vector


def arguments():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser()
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--views", type=int, default=8)
    parser.add_argument("--resolution", type=int, default=512)
    return parser.parse_args(argv)


def reset_scene():
    bpy.ops.object.select_all(action="SELECT")
    bpy.ops.object.delete(use_global=False)
    for datablocks in (bpy.data.meshes, bpy.data.curves, bpy.data.materials, bpy.data.cameras, bpy.data.lights):
        for block in list(datablocks):
            if block.users == 0:
                datablocks.remove(block)


def make_emission(name, color):
    material = bpy.data.materials.new(name)
    material.diffuse_color = (*color, 1.0)
    if bpy.app.version < (5, 0, 0):
        material.use_nodes = True
    nodes = material.node_tree.nodes
    nodes.clear()
    output = nodes.new("ShaderNodeOutputMaterial")
    emission = nodes.new("ShaderNodeEmission")
    emission.inputs["Color"].default_value = (*color, 1.0)
    material.node_tree.links.new(emission.outputs["Emission"], output.inputs["Surface"])
    return material


def bounds(mesh_objects):
    points = [obj.matrix_world @ Vector(corner) for obj in mesh_objects for corner in obj.bound_box]
    if not points:
        raise RuntimeError("Imported GLB contains no mesh objects")
    minimum = Vector(tuple(min(p[i] for p in points) for i in range(3)))
    maximum = Vector(tuple(max(p[i] for p in points) for i in range(3)))
    return (minimum + maximum) * 0.5, max((maximum - minimum).length, 0.001)


def look_at(obj, target):
    obj.rotation_euler = (Vector(target) - obj.location).to_track_quat("-Z", "Y").to_euler()



def configure_compositor(scene, mode, depth_far):
    """Route Blender's Z or normal pass to an 8-bit PNG composite (Blender 4.5/5.x)."""
    layer = scene.view_layers[0]
    layer.use_pass_z = True
    layer.use_pass_normal = True

    if bpy.app.version >= (5, 0, 0):
        # Blender 5.0 moved compositor trees to a standalone node-group datablock
        # and removed the legacy Combine/Separate/MapRange compositor nodes.
        previous = scene.compositing_node_group
        if previous is not None:
            scene.compositing_node_group = None
            if previous.users == 0:
                bpy.data.node_groups.remove(previous)

        tree = bpy.data.node_groups.new("EllaCompositor", "CompositorNodeTree")
        scene.compositing_node_group = tree
        tree.interface.new_socket(
            name="Image", in_out="OUTPUT", socket_type="NodeSocketColor"
        )
        render = tree.nodes.new("CompositorNodeRLayers")
        output = tree.nodes.new("NodeGroupOutput")
        output.is_active_output = True
        combine = tree.nodes.new("CompositorNodeCombineColor")
        combine.mode = "RGB"

        def remap(source, low, high, output_low=0.0, output_high=1.0):
            node = tree.nodes.new("ShaderNodeMapRange")
            node.clamp = True
            node.inputs["From Min"].default_value = low
            node.inputs["From Max"].default_value = high
            node.inputs["To Min"].default_value = output_low
            node.inputs["To Max"].default_value = output_high
            tree.links.new(source, node.inputs["Value"])
            return node.outputs["Result"]

        if mode == "depth":
            depth = render.outputs.get("Depth") or render.outputs.get("Z")
            if depth is None:
                raise RuntimeError("Blender Render Layers node exposes no Depth/Z output")
            value = remap(depth, 0.0, depth_far, 1.0, 0.0)
            for channel in ("Red", "Green", "Blue"):
                tree.links.new(value, combine.inputs[channel])
        elif mode == "normal":
            normal = render.outputs.get("Normal")
            if normal is None:
                raise RuntimeError("Blender Render Layers node exposes no Normal output")
            separate = tree.nodes.new("ShaderNodeSeparateXYZ")
            tree.links.new(normal, separate.inputs["Vector"])
            for channel, socket in zip(
                ("Red", "Green", "Blue"), ("X", "Y", "Z")
            ):
                value = remap(separate.outputs[socket], -1.0, 1.0)
                tree.links.new(value, combine.inputs[channel])
        else:
            raise ValueError("unsupported compositor mode: " + mode)

        tree.links.new(combine.outputs["Image"], output.inputs["Image"])
        return

    # Blender 4.x compatibility path.
    scene.use_nodes = True
    tree = scene.node_tree
    tree.nodes.clear()
    render = tree.nodes.new("CompositorNodeRLayers")
    composite = tree.nodes.new("CompositorNodeComposite")

    def remap(source, low, high, output_low=0.0, output_high=1.0):
        node = tree.nodes.new("CompositorNodeMapRange")
        node.clamp = True
        node.inputs["From Min"].default_value = low
        node.inputs["From Max"].default_value = high
        node.inputs["To Min"].default_value = output_low
        node.inputs["To Max"].default_value = output_high
        tree.links.new(source, node.inputs["Value"])
        return node.outputs["Value"]

    combine = tree.nodes.new("CompositorNodeCombRGBA")
    combine.inputs["A"].default_value = 1.0
    if mode == "depth":
        depth = render.outputs.get("Depth") or render.outputs.get("Z")
        if depth is None:
            raise RuntimeError("Blender Render Layers node exposes no Depth/Z output")
        value = remap(depth, 0.0, depth_far, 1.0, 0.0)
        for channel in ("R", "G", "B"):
            tree.links.new(value, combine.inputs[channel])
    elif mode == "normal":
        normal = render.outputs.get("Normal")
        if normal is None:
            raise RuntimeError("Blender Render Layers node exposes no Normal output")
        separate = tree.nodes.new("CompositorNodeSepXYZ")
        tree.links.new(normal, separate.inputs["Vector"])
        for channel, socket in zip(("R", "G", "B"), ("X", "Y", "Z")):
            value = remap(separate.outputs[socket], -1.0, 1.0)
            tree.links.new(value, combine.inputs[channel])
    else:
        raise ValueError("unsupported compositor mode: " + mode)
    tree.links.new(combine.outputs["Image"], composite.inputs["Image"])

def render_pass(scene, output_path, mode, depth_far):
    configure_compositor(scene, mode, depth_far)
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGBA"
    scene.render.filepath = str(output_path)
    bpy.ops.render.render(write_still=True)

def main():
    args = arguments()
    if args.views < 4 or args.views > 32:
        raise SystemExit("--views must be between 4 and 32")
    if args.resolution < 128 or args.resolution > 1024:
        raise SystemExit("--resolution must be between 128 and 1024")
    source = args.input.resolve()
    output = args.output.resolve()
    if not source.is_file() or source.suffix.lower() != ".glb":
        raise SystemExit("input must be an existing .glb file")
    output.mkdir(parents=True, exist_ok=True)
    reset_scene()
    bpy.ops.import_scene.gltf(filepath=str(source))
    meshes = [obj for obj in bpy.context.scene.objects if obj.type == "MESH"]
    center, diagonal = bounds(meshes)
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_EEVEE_NEXT" if "BLENDER_EEVEE_NEXT" in bpy.types.RenderSettings.bl_rna.properties["engine"].enum_items.keys() else "BLENDER_EEVEE"
    scene.render.resolution_x = args.resolution
    scene.render.resolution_y = args.resolution
    scene.render.resolution_percentage = 100
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGBA"
    scene.render.film_transparent = False
    scene.render.image_settings.compression = 20
    scene.render.engine
    scene.view_settings.view_transform = "Standard"
    scene.view_settings.look = "Medium High Contrast"
    scene.world.color = (0.025, 0.025, 0.025)

    camera_data = bpy.data.cameras.new("EllaMultiViewCamera")
    camera = bpy.data.objects.new("EllaMultiViewCamera", camera_data)
    scene.collection.objects.link(camera)
    scene.camera = camera
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = diagonal * 1.45
    camera.data.lens = 50
    camera.data.clip_start = 0.01
    camera.data.clip_end = diagonal * 5.0

    key_data = bpy.data.lights.new("EllaKey", "AREA")
    key = bpy.data.objects.new("EllaKey", key_data)
    scene.collection.objects.link(key)
    key.location = center + Vector((diagonal, -diagonal, diagonal * 1.5))
    key.data.energy = 1200
    key.data.shape = "DISK"
    key.data.size = diagonal * 0.9
    look_at(key, center)

    fill_data = bpy.data.lights.new("EllaFill", "AREA")
    fill = bpy.data.objects.new("EllaFill", fill_data)
    scene.collection.objects.link(fill)
    fill.location = center + Vector((-diagonal, diagonal, diagonal * 0.4))
    fill.data.energy = 450
    fill.data.size = diagonal
    look_at(fill, center)

    mask_material = make_emission("EllaSilhouetteWhite", (1.0, 1.0, 1.0))
    original_materials = {obj.name: list(obj.data.materials)[:] for obj in meshes}
    original_world = scene.world.color[:]
    original_transform = scene.view_settings.view_transform
    metadata = {
        "source": source.name, "views": [], "resolution": args.resolution,
        "renderer": bpy.app.version_string, "format_version": 1,
        "outputs": ["rgb PNG", "silhouette PNG", "depth PNG", "camera-space normal PNG"],
        "depth_encoding": "grayscale; white=near, black=far; normalized per asset using camera clip range",
        "normal_encoding": "RGB encodes camera-space normal components from [-1,1] to [0,1]"
    }
    try:
        for index in range(args.views):
            angle = 2.0 * math.pi * index / args.views
            direction = Vector((math.cos(angle), math.sin(angle), 0.32)).normalized()
            camera.location = center + direction * diagonal * 2.4
            look_at(camera, center)
            stem = "view_{:02d}".format(index)
            scene.render.filepath = str(output / (stem + ".png"))
            scene.render.image_settings.file_format = "PNG"
            scene.render.image_settings.color_mode = "RGBA"
            scene.view_layers[0].material_override = None
            scene.render.filepath = str(output / (stem + ".png"))
            bpy.ops.render.render(write_still=True)

            render_pass(scene, output / (stem + "_depth.png"), "depth", diagonal * 5.0)
            render_pass(scene, output / (stem + "_normal.png"), "normal", diagonal * 5.0)
            if bpy.app.version < (5, 0, 0):
                scene.use_nodes = False
            else:
                group = scene.compositing_node_group
                scene.compositing_node_group = None
                if group is not None and group.users == 0:
                    bpy.data.node_groups.remove(group)

            scene.view_layers[0].material_override = mask_material
            scene.world.color = (0.0, 0.0, 0.0)
            scene.render.filepath = str(output / (stem + "_mask.png"))
            scene.render.image_settings.color_mode = "BW"
            bpy.ops.render.render(write_still=True)
            scene.view_layers[0].material_override = None
            scene.world.color = original_world
            scene.render.image_settings.color_mode = "RGBA"
            metadata["views"].append({
                "index": index, "azimuth_degrees": round(math.degrees(angle), 3),
                "elevation_degrees": round(math.degrees(math.atan2(0.32, 1.0)), 3),
                "rgb": stem + ".png", "mask": stem + "_mask.png",
                "depth": stem + "_depth.png", "normal": stem + "_normal.png"
            })
    finally:
        for obj in meshes:
            obj.data.materials.clear()
            for material in original_materials[obj.name]:
                obj.data.materials.append(material)
        scene.view_layers[0].material_override = None
        scene.view_layers[0].use_pass_z = False
        scene.view_layers[0].use_pass_normal = False
        if bpy.app.version < (5, 0, 0):
            scene.use_nodes = False
        else:
            group = scene.compositing_node_group
            scene.compositing_node_group = None
            if group is not None and group.users == 0:
                bpy.data.node_groups.remove(group)
        scene.world.color = original_world
        scene.view_settings.view_transform = original_transform
    (output / "multiview.json").write_text(json.dumps(metadata, indent=2), encoding="utf-8")
    print("Ella multi-view complete:", output)


if __name__ == "__main__":
    main()
