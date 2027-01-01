#!/usr/bin/env python3
"""Render per-mesh visible-part masks and export geometry/transform metadata from a GLB."""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import re
import sys
from pathlib import Path

import bpy
import bmesh
from mathutils import Vector


def arguments():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser()
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--views", type=int, default=8)
    parser.add_argument("--resolution", type=int, default=256)
    parser.add_argument("--max-parts", type=int, default=128)
    return parser.parse_args(argv)


def look_at(obj, target):
    obj.rotation_euler = (Vector(target) - obj.location).to_track_quat("-Z", "Y").to_euler()


def add_rgb_lighting(scene, center, diagonal):
    """Add broad neutral studio lighting so source materials remain readable."""
    scene.world.color = (0.18, 0.18, 0.18)
    positions = (
        Vector((1.0, -1.5, 1.8)),
        Vector((-1.5, -0.5, 0.8)),
        Vector((0.2, 1.6, 1.2)),
    )
    for index, direction in enumerate(positions):
        data = bpy.data.lights.new(f"EllaPartFill{index}", type="AREA")
        data.energy = 1200.0 * max(diagonal, 0.1)
        data.shape = "DISK"
        data.size = max(diagonal * 1.4, 0.5)
        light = bpy.data.objects.new(f"EllaPartFill{index}", data)
        scene.collection.objects.link(light)
        light.location = center + direction.normalized() * diagonal * 1.8
        look_at(light, center)


def emission(name, color):
    material = bpy.data.materials.new(name)
    material.diffuse_color = (*color, 1.0)
    if bpy.app.version < (5, 0, 0):
        material.use_nodes = True
    nodes = material.node_tree.nodes
    nodes.clear()
    output = nodes.new("ShaderNodeOutputMaterial")
    shader = nodes.new("ShaderNodeEmission")
    shader.inputs["Color"].default_value = (*color, 1.0)
    material.node_tree.links.new(shader.outputs["Emission"], output.inputs["Surface"])
    return material


def safe_id(value):
    value = re.sub(r"[^A-Za-z0-9_-]+", "_", value).strip("_")
    return value[:64] or "part"


def split_disconnected_meshes(source_objects):
    """Split each mesh into edge-connected face components without changing the source GLB."""
    result = []
    for source_obj in source_objects:
        bm = bmesh.new()
        bm.from_mesh(source_obj.data)
        bm.faces.ensure_lookup_table()
        bm.faces.index_update()
        unseen = set(bm.faces)
        components = []
        while unseen:
            seed = unseen.pop()
            stack = [seed]
            component = {seed}
            while stack:
                face = stack.pop()
                for edge in face.edges:
                    for neighbor in edge.link_faces:
                        if neighbor in unseen:
                            unseen.remove(neighbor)
                            component.add(neighbor)
                            stack.append(neighbor)
            components.append(sorted(face.index for face in component))
        components.sort(key=lambda indices: indices[0] if indices else -1)

        if len(components) <= 1:
            source_obj["ella_source_object_name"] = source_obj.name
            source_obj["ella_source_mesh_name"] = source_obj.data.name
            source_obj["ella_component_index"] = 0
            source_obj["ella_component_count"] = max(1, len(components))
            source_obj["ella_segmentation_method"] = (
                "single_connected_component" if components else "source_mesh_no_faces"
            )
            result.append(source_obj)
            bm.free()
            continue

        collection = source_obj.users_collection[0] if source_obj.users_collection else bpy.context.scene.collection
        source_matrix = source_obj.matrix_world.copy()
        source_parent = source_obj.parent
        source_name = source_obj.name
        source_mesh_name = source_obj.data.name
        source_materials = list(source_obj.data.materials)
        for component_index, face_indices in enumerate(components):
            component_bm = bm.copy()
            component_bm.faces.ensure_lookup_table()
            component_bm.faces.index_update()
            keep = set(face_indices)
            remove_faces = [face for face in component_bm.faces if face.index not in keep]
            if remove_faces:
                bmesh.ops.delete(component_bm, geom=remove_faces, context="FACES")
            loose_edges = [edge for edge in component_bm.edges if not edge.link_faces]
            if loose_edges:
                bmesh.ops.delete(component_bm, geom=loose_edges, context="EDGES")
            loose_vertices = [vertex for vertex in component_bm.verts if not vertex.link_edges]
            if loose_vertices:
                bmesh.ops.delete(component_bm, geom=loose_vertices, context="VERTS")

            mesh_data = bpy.data.meshes.new(f"{source_mesh_name}_component_{component_index:03d}")
            component_bm.to_mesh(mesh_data)
            component_bm.free()
            mesh_data.update()
            for material in source_materials:
                mesh_data.materials.append(material)

            object_name = f"{source_name}__component_{component_index:03d}"
            component_obj = bpy.data.objects.new(object_name, mesh_data)
            collection.objects.link(component_obj)
            component_obj.parent = source_parent
            component_obj.matrix_world = source_matrix
            component_obj["ella_source_object_name"] = source_name
            component_obj["ella_source_mesh_name"] = source_mesh_name
            component_obj["ella_component_index"] = component_index
            component_obj["ella_component_count"] = len(components)
            component_obj["ella_segmentation_method"] = "connected_face_component"
            result.append(component_obj)

        # Keep the original node hidden rather than deleting it: other imported
        # nodes may be parented to it, and their hierarchy must remain intact.
        source_obj.hide_render = True
        source_obj.hide_viewport = True
        source_obj.hide_set(True)
        bm.free()

    return sorted(result, key=lambda obj: (obj.get("ella_source_object_name", obj.name),
                                           int(obj.get("ella_component_index", 0)), obj.name))


def mesh_metadata(obj, index, depsgraph):
    evaluated = obj.evaluated_get(depsgraph)
    mesh = evaluated.to_mesh()
    try:
        vertex_count = len(mesh.vertices)
        polygon_count = len(mesh.polygons)
        triangle_count = sum(max(0, len(poly.vertices) - 2) for poly in mesh.polygons)
    finally:
        evaluated.to_mesh_clear()
    corners = [obj.matrix_world @ Vector(corner) for corner in obj.bound_box]
    minimum = [min(point[i] for point in corners) for i in range(3)]
    maximum = [max(point[i] for point in corners) for i in range(3)]
    matrix = [[float(obj.matrix_world[row][col]) for col in range(4)] for row in range(4)]
    return {
        "part_index": index,
        "part_id": f"part_{index:03d}_{safe_id(obj.name)}",
        "source_object_name": obj.get("ella_source_object_name", obj.name),
        "source_mesh_name": obj.get("ella_source_mesh_name", obj.data.name),
        "component_index": int(obj.get("ella_component_index", 0)),
        "component_count": int(obj.get("ella_component_count", 1)),
        "segmentation_method": obj.get("ella_segmentation_method", "source_mesh_object"),
        "parent_object_name": obj.parent.name if obj.parent else None,
        "vertex_count": vertex_count,
        "polygon_count": polygon_count,
        "triangle_count": triangle_count,
        "material_names": [slot.material.name if slot.material else None for slot in obj.material_slots],
        "world_transform_matrix": matrix,
        "world_bounds_min": minimum,
        "world_bounds_max": maximum,
        "world_dimensions": [maximum[i] - minimum[i] for i in range(3)],
        "semantic_label": None,
        "semantic_label_status": "unlabeled_source_mesh",
    }


def main():
    args = arguments()
    if args.views < 4 or args.views > 32:
        raise SystemExit("--views must be between 4 and 32")
    if args.resolution < 128 or args.resolution > 1024:
        raise SystemExit("--resolution must be between 128 and 1024")
    if args.max_parts < 1 or args.max_parts > 512:
        raise SystemExit("--max-parts must be between 1 and 512")
    source, output = args.input.resolve(), args.output.resolve()
    if not source.is_file() or source.suffix.lower() != ".glb":
        raise SystemExit("input must be an existing .glb file")
    output.mkdir(parents=True, exist_ok=True)
    bpy.ops.object.select_all(action="SELECT")
    bpy.ops.object.delete(use_global=False)
    bpy.ops.import_scene.gltf(filepath=str(source))
    meshes = sorted((obj for obj in bpy.context.scene.objects if obj.type == "MESH"), key=lambda item: item.name)
    # glTF nodes may share one mesh datablock; give each object its own material slots
    # so the per-object mask override cannot unintentionally recolor sibling instances.
    for obj in meshes:
        if obj.data.users > 1:
            obj.data = obj.data.copy()
    if not meshes:
        raise RuntimeError("GLB contains no mesh objects")
    meshes = split_disconnected_meshes(meshes)
    if len(meshes) > args.max_parts:
        raise RuntimeError(f"GLB produced {len(meshes)} mesh components; limit is {args.max_parts}")
    depsgraph = bpy.context.evaluated_depsgraph_get()
    parts = [mesh_metadata(obj, index, depsgraph) for index, obj in enumerate(meshes)]
    points = [obj.matrix_world @ Vector(corner) for obj in meshes for corner in obj.bound_box]
    center = sum(points, Vector((0.0, 0.0, 0.0))) / len(points)
    diagonal = max((max(p[i] for p in points) - min(p[i] for p in points) for i in range(3)))
    diagonal = max(diagonal * math.sqrt(3.0), 0.001)

    scene = bpy.context.scene
    engines = bpy.types.RenderSettings.bl_rna.properties["engine"].enum_items.keys()
    scene.render.engine = "BLENDER_EEVEE_NEXT" if "BLENDER_EEVEE_NEXT" in engines else "BLENDER_EEVEE"
    scene.render.resolution_x = args.resolution
    scene.render.resolution_y = args.resolution
    scene.render.resolution_percentage = 100
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "BW"
    scene.render.image_settings.compression = 20
    scene.render.film_transparent = False
    scene.view_settings.view_transform = "Standard"
    scene.world.color = (0.0, 0.0, 0.0)

    camera_data = bpy.data.cameras.new("EllaPartCamera")
    camera = bpy.data.objects.new("EllaPartCamera", camera_data)
    scene.collection.objects.link(camera)
    scene.camera = camera
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = diagonal * 1.55
    camera.data.clip_start = 0.001
    camera.data.clip_end = diagonal * 6.0

    white = emission("EllaPartMaskWhite", (1.0, 1.0, 1.0))
    black = emission("EllaPartMaskBlack", (0.0, 0.0, 0.0))
    originals = {obj.name: list(obj.data.materials) for obj in meshes}
    original_indices = {obj.name: [poly.material_index for poly in obj.data.polygons] for obj in meshes}
    original_world = scene.world.color[:]
    mask_records = []
    rgb_records = []
    try:
        add_rgb_lighting(scene, center, diagonal)
        # Capture the original textured/material appearance from exactly the same
        # cameras used for masks. These aligned RGB views let the vision model
        # identify what each highlighted component actually is.
        scene.render.image_settings.color_mode = "RGBA"
        rgb_dir = output / "views_rgb"
        rgb_dir.mkdir(parents=True, exist_ok=True)
        for view_index in range(args.views):
            angle = 2.0 * math.pi * view_index / args.views
            direction = Vector((math.cos(angle), math.sin(angle), 0.35)).normalized()
            camera.location = center + direction * diagonal * 2.6
            look_at(camera, center)
            scene.render.filepath = str(rgb_dir / f"view_{view_index:02d}.png")
            bpy.ops.render.render(write_still=True)
            rgb_records.append({
                "view_index": view_index,
                "file": (Path("views_rgb") / f"view_{view_index:02d}.png").as_posix(),
            })

        scene.render.image_settings.color_mode = "BW"
        for view_index in range(args.views):
            angle = 2.0 * math.pi * view_index / args.views
            direction = Vector((math.cos(angle), math.sin(angle), 0.35)).normalized()
            camera.location = center + direction * diagonal * 2.6
            look_at(camera, center)
            for target_index, target in enumerate(meshes):
                for obj in meshes:
                    obj.data.materials.clear()
                    obj.data.materials.append(white if obj == target else black)
                    # A GLB may contain polygons assigned to material slots > 0.
                    # Collapse indices while rendering a single-color part mask.
                    for polygon in obj.data.polygons:
                        polygon.material_index = 0
                relative = Path("parts") / parts[target_index]["part_id"]
                target_dir = output / relative
                target_dir.mkdir(parents=True, exist_ok=True)
                filename = f"view_{view_index:02d}.png"
                scene.render.filepath = str(target_dir / filename)
                bpy.ops.render.render(write_still=True)
                mask_records.append({
                    "part_id": parts[target_index]["part_id"],
                    "view_index": view_index,
                    "file": (relative / filename).as_posix(),
                })
    finally:
        for obj in meshes:
            obj.data.materials.clear()
            for material in originals[obj.name]:
                obj.data.materials.append(material)
            for polygon, material_index in zip(obj.data.polygons, original_indices[obj.name]):
                polygon.material_index = material_index
        scene.world.color = original_world

    manifest = {
        "format": "ella_part_geometry_dataset",
        "version": 1,
        "source_file": source.name,
        "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
        "blender_version": bpy.app.version_string,
        "views": args.views,
        "resolution": args.resolution,
        "part_count": len(parts),
        "parts": parts,
        "rgb_views": rgb_records,
        "visible_part_masks": mask_records,
        "limitations": [
            "Disconnected face-connected components are split into separate dataset parts.",
            "Components joined by shared edges remain one part even if they represent different semantic pieces.",
            "The original GLB is never modified; component objects exist only in the temporary Blender scene.",
            "Semantic labels are intentionally empty and require human review.",
            "Masks preserve occlusion between source mesh objects; they are not amodal masks.",
            "Geometry metadata describes the imported source and does not create or modify meshes.",
        ],
    }
    (output / "parts_geometry.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Ella part dataset complete: {len(parts)} mesh components, {len(mask_records)} masks")


if __name__ == "__main__":
    main()
