package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/**
 * Deterministic procedural polygon modelling primitives used by the editor and Ella.
 * All generated meshes use the same validated MeshData contract as imported geometry.
 */
object ProceduralMeshFactory {
    private const val MAX_VERTICES = 65536
    private const val MAX_INDICES = 32768

    fun fromAction(action: JSONObject): MeshData {
        val name = action.optString("name", "Procedural mesh").take(80)
        val type = action.optString("shape", "rounded_box").lowercase()
        val artDirection = resolveActionArtDirection(action)
        val mesh = when (type) {
            "box", "rounded_box", "beveled_box" -> {
                val requestedBevel = action.optDouble("bevel", if (type == "box") 0.0 else 0.08).toFloat()
                val bevel = when (artDirection?.string("edge_policy")) {
                    "hard" -> 0f
                    "chamfer_broad" -> requestedBevel * 1.5f
                    else -> requestedBevel
                }
                roundedBox(
                    name,
                    action.optDouble("width", 1.0).toFloat(),
                    action.optDouble("height", 1.0).toFloat(),
                    action.optDouble("depth", 1.0).toFloat(),
                    bevel,
                    action.optInt("segments", 3)
                )
            }
            "ellipsoid" -> ellipsoid(
                name,
                action.optDouble("radius_x", action.optDouble("width", 1.0) / 2.0).toFloat(),
                action.optDouble("radius_y", action.optDouble("height", 1.0) / 2.0).toFloat(),
                action.optDouble("radius_z", action.optDouble("depth", 1.0) / 2.0).toFloat(),
                action.optInt("segments", 32),
                action.optInt("rings", 16)
            )
            "torus" -> torus(
                name,
                action.optDouble("major_radius", 0.5).toFloat(),
                action.optDouble("minor_radius", 0.12).toFloat(),
                action.optInt("segments", 32),
                action.optInt("tube_segments", 12)
            )
            "lathe" -> {
                val profile = action.optJSONArray("profile") ?: error("lathe requires profile [[radius,y], ...]")
                val points = (0 until profile.length()).map { i ->
                    val p = profile.optJSONArray(i) ?: error("Invalid lathe profile point")
                    require(p.length() >= 2)
                    p.getDouble(0).toFloat() to p.getDouble(1).toFloat()
                }
                lathe(name, points, action.optInt("segments", 32))
            }
            "smooth_sweep" -> {
                val path = action.optJSONArray("path") ?: error("smooth_sweep requires path [[x,y,z], ...]")
                val points = (0 until path.length()).map { i ->
                    val p = path.optJSONArray(i) ?: error("Invalid smooth sweep path point")
                    require(p.length() >= 3)
                    Vec3(p.getDouble(0).toFloat(), p.getDouble(1).toFloat(), p.getDouble(2).toFloat())
                }
                smoothSweep(name, points, action.optDouble("radius", 0.08).toFloat(),
                    action.optInt("segments", 10), action.optInt("curve_segments", 6))
            }
            "sweep" -> {
                val path = action.optJSONArray("path") ?: error("sweep requires path [[x,y,z], ...]")
                val points = (0 until path.length()).map { i ->
                    val p = path.optJSONArray(i) ?: error("Invalid sweep path point")
                    require(p.length() >= 3)
                    Vec3(p.getDouble(0).toFloat(), p.getDouble(1).toFloat(), p.getDouble(2).toFloat())
                }
                sweep(name, points, action.optDouble("radius", 0.08).toFloat(), action.optInt("segments", 10))
            }
            "loft" -> {
                val profileJson = action.optJSONArray("profile") ?: error("loft requires a convex profile [[x,y], ...]")
                val profile = (0 until profileJson.length()).map { i ->
                    val point = profileJson.optJSONArray(i) ?: error("Invalid loft profile point")
                    require(point.length() >= 2)
                    point.getDouble(0).toFloat() to point.getDouble(1).toFloat()
                }
                val sectionsJson = action.optJSONArray("sections") ?: error("loft requires sections")
                val sections = (0 until sectionsJson.length()).map { i ->
                    val section = sectionsJson.optJSONObject(i) ?: error("Invalid loft section")
                    listOf(
                        section.optDouble("z", Double.NaN).toFloat(),
                        section.optDouble("scale_x", 1.0).toFloat(),
                        section.optDouble("scale_y", 1.0).toFloat(),
                        section.optDouble("offset_x", 0.0).toFloat(),
                        section.optDouble("offset_y", 0.0).toFloat()
                    )
                }
                loft(name, profile, sections)
            }
            "extrude" -> {
                val polygon = action.optJSONArray("profile") ?: error("extrude requires convex profile [[x,y], ...]")
                val points = (0 until polygon.length()).map { i ->
                    val p = polygon.optJSONArray(i) ?: error("Invalid extrusion profile point")
                    require(p.length() >= 2)
                    p.getDouble(0).toFloat() to p.getDouble(1).toFloat()
                }
                extrude(name, points, action.optDouble("depth", 0.2).toFloat())
            }
            else -> error("Unsupported procedural shape: $type")
        }
        val modified = MeshModifierStack.apply(mesh, action.optJSONArray("modifiers"))
        val axisAligned = if (type == "lathe") orientLatheAxis(modified, action.optString("axis", "y")) else modified
        val refined = if (action.optBoolean("subdivide", false)) subdivide(axisAligned) else axisAligned
        val uvMesh = if (refined.uvs.isEmpty()) withCylindricalUv(refined) else refined
        val errors = uvMesh.validate()
        require(errors.isEmpty()) { errors.joinToString("; ") }
        val quality = MeshQualityAnalyzer.inspect(uvMesh)
        require(quality.degenerateTriangles == 0) { "Generated mesh contains ${quality.degenerateTriangles} degenerate triangles" }
        require(quality.nonManifoldEdges == 0) { "Generated mesh contains non-manifold edges" }
        require(quality.normalOrientationErrors == 0) {
            "Generated mesh has ${quality.normalOrientationErrors} triangles with normals facing inward"
        }
        require(uvMesh.vertexCount <= MAX_VERTICES && uvMesh.indices.size <= MAX_INDICES) {
            "Mesh exceeds editor limits (65,536 vertices / 32,768 indices)"
        }
        return uvMesh
    }

    /**
     * Optional action contract:
     * "art_direction": {
     *   "profile": { ... Ella Art Direction profile v0.2.0 ... },
     *   "category": "prop|character|environment",
     *   "overrides": { ... optional per-asset values ... }
     * }
     */
    private fun resolveActionArtDirection(action: JSONObject): ArtDirectionProfile.Resolved? {
        if (!action.has("art_direction")) return null
        val config = action.optJSONObject("art_direction")
            ?: error("art_direction must be an object")
        require(config.keys().asSequence().all { it in setOf("profile", "category", "overrides") }) {
            "art_direction contains an unknown field"
        }
        val profile = config.optJSONObject("profile")
            ?: error("art_direction.profile must contain an Ella Art Direction profile object")
        val category = config.optString("category", "")
        require(!config.has("overrides") || config.optJSONObject("overrides") != null) {
            "art_direction.overrides must be an object"
        }
        val overrides = config.optJSONObject("overrides") ?: JSONObject()
        return ArtDirectionProfile.resolve(profile.toString(), category, overrides) { message ->
            // The caller can retain this diagnostic in the action report without affecting geometry.
            action.optJSONArray("diagnostics")?.put(message)
        }
    }

    /** Reorients the lathe's local +Y revolution axis without changing its topology or UVs. */
    private fun orientLatheAxis(mesh: MeshData, axisValue: String): MeshData {
        return when (axisValue.lowercase()) {
            "y", "" -> mesh
            "z" -> mesh.copy(
                positions = mesh.positions.chunked(3).flatMap { listOf(it[0], -it[2], it[1]) },
                normals = mesh.normals.chunked(3).flatMap { listOf(it[0], -it[2], it[1]) }
            )
            "x" -> mesh.copy(
                positions = mesh.positions.chunked(3).flatMap { listOf(it[1], -it[0], it[2]) },
                normals = mesh.normals.chunked(3).flatMap { listOf(it[1], -it[0], it[2]) }
            )
            else -> error("Unsupported lathe axis: $axisValue (use x, y or z)")
        }
    }

    data class Vec3(val x: Float, val y: Float, val z: Float) {
        operator fun plus(b: Vec3) = Vec3(x+b.x,y+b.y,z+b.z)
        operator fun minus(b: Vec3) = Vec3(x-b.x,y-b.y,z-b.z)
        operator fun times(s: Float) = Vec3(x*s,y*s,z*s)
        fun dot(b: Vec3) = x*b.x+y*b.y+z*b.z
        fun cross(b: Vec3) = Vec3(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x)
        fun length() = sqrt(dot(this))
        fun normalized(): Vec3 { val l=length(); return if(l>1e-8f) this*(1f/l) else Vec3(0f,1f,0f) }
        fun floats() = listOf(x,y,z)
    }

    /** A six-sided grid box with rounded/bevelled edges; bevel=0 produces a hard box. */
    fun roundedBox(name: String, width: Float, height: Float, depth: Float, bevel: Float, segments: Int): MeshData {
        require(listOf(width,height,depth,bevel).all { it.isFinite() } && width>0 && height>0 && depth>0 && bevel>=0)
        val n=segments.coerceIn(1,12)
        val hx=width/2; val hy=height/2; val hz=depth/2
        val b=bevel.coerceAtMost(minOf(hx,hy,hz)*0.95f)
        val positions=mutableListOf<Float>(); val uvs=mutableListOf<Float>(); val indices=mutableListOf<Int>()
        // Separate face vertices preserve clean per-face UV islands.
        val faces = listOf(
            Triple(Vec3(1f,0f,0f),Vec3(0f,0f,-1f),Vec3(0f,1f,0f)),
            Triple(Vec3(-1f,0f,0f),Vec3(0f,0f,1f),Vec3(0f,1f,0f)),
            Triple(Vec3(0f,1f,0f),Vec3(1f,0f,0f),Vec3(0f,0f,-1f)),
            Triple(Vec3(0f,-1f,0f),Vec3(1f,0f,0f),Vec3(0f,0f,1f)),
            Triple(Vec3(0f,0f,1f),Vec3(1f,0f,0f),Vec3(0f,1f,0f)),
            Triple(Vec3(0f,0f,-1f),Vec3(-1f,0f,0f),Vec3(0f,1f,0f))
        )
        val half=Vec3(hx,hy,hz)
        fun project(v: Vec3): Vec3 {
            if (b<=1e-6f) return Vec3(v.x*hx,v.y*hy,v.z*hz)
            val inner=Vec3((hx-b).coerceAtLeast(0f),(hy-b).coerceAtLeast(0f),(hz-b).coerceAtLeast(0f))
            val q=Vec3(v.x*hx,v.y*hy,v.z*hz)
            val c=Vec3(q.x.coerceIn(-inner.x,inner.x),q.y.coerceIn(-inner.y,inner.y),q.z.coerceIn(-inner.z,inner.z))
            return c+(q-c).normalized()*b
        }
        for ((normal,uAxis,vAxis) in faces) {
            val base=positions.size/3
            for (y in 0..n) for (x in 0..n) {
                val u=x.toFloat()/n*2f-1f; val v=y.toFloat()/n*2f-1f
                val p=project(normal+uAxis*u+vAxis*v)
                positions.addAll(p.floats()); uvs.add(x.toFloat()/n); uvs.add(y.toFloat()/n)
            }
            for (y in 0 until n) for (x in 0 until n) {
                val a=base+y*(n+1)+x; val c=a+n+1
                // Face basis is selected so this winding follows the face normal.
                indices.addAll(listOf(a,a+1,c,a+1,c+1,c))
            }
        }
        val mesh=MeshData(name=name,positions=positions,indices=indices,uvs=uvs)
        return withComputedNormals(mesh, smooth = b>1e-6f)
    }

    /** Smooth closed ellipsoid surface with explicit pole fans and a continuous UV layout. */
    fun ellipsoid(name: String, radiusX: Float, radiusY: Float, radiusZ: Float, segments: Int, rings: Int): MeshData {
        require(listOf(radiusX, radiusY, radiusZ).all { it.isFinite() && it > 1e-4f })
        val sides = segments.coerceIn(8, 96)
        val vertical = rings.coerceIn(4, 48)
        val positions = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        val indices = mutableListOf<Int>()
        // Single vertices at the poles prevent zero-area triangles.
        positions.addAll(listOf(0f, radiusY, 0f)); uvs.add(0.5f); uvs.add(0f)
        for (ring in 1 until vertical) {
            val latitude = PI.toFloat() * 0.5f - PI.toFloat() * ring / vertical
            val y = radiusY * sin(latitude)
            val radial = cos(latitude)
            for (side in 0..sides) {
                val longitude = 2f * PI.toFloat() * side / sides
                positions.addAll(listOf(radiusX * radial * cos(longitude), y, radiusZ * radial * sin(longitude)))
                uvs.add(side.toFloat() / sides); uvs.add(ring.toFloat() / vertical)
            }
        }
        val bottomIndex = positions.size / 3
        positions.addAll(listOf(0f, -radiusY, 0f)); uvs.add(0.5f); uvs.add(1f)
        val firstRing = 1
        for (side in 0 until sides) {
            val a = firstRing + side
            indices.addAll(listOf(0, a + 1, a))
        }
        for (ring in 0 until vertical - 2) {
            val rowA = firstRing + ring * (sides + 1)
            val rowB = rowA + sides + 1
            for (side in 0 until sides) {
                val a = rowA + side; val b = rowB + side
                indices.addAll(listOf(a, a + 1, b, a + 1, b + 1, b))
            }
        }
        val lastRing = firstRing + (vertical - 2) * (sides + 1)
        for (side in 0 until sides) {
            val a = lastRing + side
            indices.addAll(listOf(bottomIndex, a, a + 1))
        }
        return withComputedNormals(MeshData(name = name, positions = positions, indices = indices, uvs = uvs), true)
    }

    /** Closed torus surface; useful for rings, rounded trim and tubular furniture details. */
    fun torus(name: String, majorRadius: Float, minorRadius: Float, segments: Int, tubeSegments: Int): MeshData {
        require(majorRadius.isFinite() && minorRadius.isFinite() && majorRadius > minorRadius && minorRadius > 1e-4f)
        val around = segments.coerceIn(8, 96)
        val tube = tubeSegments.coerceIn(6, 48)
        val positions = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        val indices = mutableListOf<Int>()
        for (i in 0..around) {
            val u = 2f * PI.toFloat() * i / around
            for (j in 0..tube) {
                val v = 2f * PI.toFloat() * j / tube
                val radial = majorRadius + minorRadius * cos(v)
                positions.addAll(listOf(radial * cos(u), minorRadius * sin(v), radial * sin(u)))
                uvs.add(i.toFloat() / around); uvs.add(j.toFloat() / tube)
            }
        }
        for (i in 0 until around) for (j in 0 until tube) {
            val a = i * (tube + 1) + j
            val b = a + tube + 1
            // Winding is outward from the torus surface.
            indices.addAll(listOf(a, a + 1, b, a + 1, b + 1, b))
        }
        return withComputedNormals(MeshData(name = name, positions = positions, indices = indices, uvs = uvs), true)
    }

    /** Revolves a radius/height profile around Y; suitable for turned legs, knobs and feet. */
    fun lathe(name: String, profile: List<Pair<Float,Float>>, segments: Int): MeshData {
        require(profile.size>=2 && profile.all { it.first.isFinite() && it.second.isFinite() && it.first>=0f })
        val sides=segments.coerceIn(6,96)
        val positions=mutableListOf<Float>(); val uvs=mutableListOf<Float>(); val indices=mutableListOf<Int>()
        profile.forEachIndexed { row,p ->
            for (s in 0..sides) {
                val angle=2f*PI.toFloat()*s/sides
                positions.add(p.first*cos(angle)); positions.add(p.second); positions.add(p.first*sin(angle))
                uvs.add(s.toFloat()/sides); uvs.add(row.toFloat()/(profile.size-1))
            }
        }
        for (row in 0 until profile.lastIndex) for (s in 0 until sides) {
            val a=row*(sides+1)+s; val b=a+sides+1
            // A zero-radius profile endpoint is a pole. Adjacent seam vertices
            // coincide there, so emit one triangle per segment instead of a
            // degenerate quad pair. This keeps pointed lathe profiles valid.
            if (profile[row].first > 1e-6f) indices.addAll(listOf(a,b,a+1))
            if (profile[row + 1].first > 1e-6f) indices.addAll(listOf(a+1,b,b+1))
        }
        return withComputedNormals(MeshData(name=name,positions=positions,indices=indices,uvs=uvs), true)
    }

    /** Parallel-transport-like tube sweep along a polyline; good for curved rails and bent supports. */
    fun sweep(name: String, path: List<Vec3>, radius: Float, segments: Int): MeshData {
        require(path.size>=2 && radius.isFinite() && radius>0f)
        val sides=segments.coerceIn(6,32)
        val positions=mutableListOf<Float>(); val uvs=mutableListOf<Float>(); val indices=mutableListOf<Int>()
        var previousNormal: Vec3?=null
        path.forEachIndexed { i,p ->
            val tangent=(path[(i+1).coerceAtMost(path.lastIndex)]-path[(i-1).coerceAtLeast(0)]).normalized()
            var reference=previousNormal ?: if(abs(tangent.y)<0.9f) Vec3(0f,1f,0f) else Vec3(1f,0f,0f)
            var normal=(reference-tangent*reference.dot(tangent)).normalized()
            if(normal.length()<1e-5f) normal=Vec3(1f,0f,0f)
            val binormal=tangent.cross(normal).normalized()
            previousNormal=normal
            for(s in 0..sides){
                val angle=2f*PI.toFloat()*s/sides
                val radial=normal*cos(angle)+binormal*sin(angle)
                val v=p+radial*radius
                positions.addAll(v.floats()); uvs.add(s.toFloat()/sides); uvs.add(i.toFloat()/(path.size-1))
            }
        }
        for(row in 0 until path.lastIndex) for(s in 0 until sides){
            val a=row*(sides+1)+s; val b=a+sides+1
            indices.addAll(listOf(a,a+1,b,a+1,b+1,b))
        }
        return withComputedNormals(MeshData(name=name,positions=positions,indices=indices,uvs=uvs),true)
    }

    /** Catmull-Rom-smoothed tube sweep for continuous curved rails and arm supports. */
    fun smoothSweep(name: String, path: List<Vec3>, radius: Float, segments: Int, curveSegments: Int): MeshData {
        require(path.size >= 2 && path.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
        require(path.zipWithNext().all { (a, b) -> (b - a).length() > 1e-5f }) {
            "Smooth sweep control points must not be duplicated"
        }
        val steps = curveSegments.coerceIn(2, 16)
        val sampled = mutableListOf<Vec3>()
        for (i in 0 until path.lastIndex) {
            val p0 = path[(i - 1).coerceAtLeast(0)]
            val p1 = path[i]
            val p2 = path[i + 1]
            val p3 = path[(i + 2).coerceAtMost(path.lastIndex)]
            for (step in 0 until steps) {
                val t = step.toFloat() / steps
                val t2 = t * t
                val t3 = t2 * t
                val point = (p1 * 2f +
                    (p2 - p0) * t +
                    (p0 * 2f - p1 * 5f + p2 * 4f - p3) * t2 +
                    (p0 * -1f + p1 * 3f - p2 * 3f + p3) * t3) * 0.5f
                sampled.add(point)
            }
        }
        sampled.add(path.last())
        return sweep(name, sampled, radius, segments)
    }

    /** Extrudes a convex 2D polygon symmetrically along Z. */
    fun extrude(name: String, polygon: List<Pair<Float,Float>>, depth: Float): MeshData {
        require(polygon.size>=3 && depth.isFinite() && depth>0f && polygon.all { it.first.isFinite() && it.second.isFinite() })
        require(isConvex(polygon)) { "Extrusion currently requires a convex, non-self-intersecting profile" }
        val points=if(signedArea(polygon)>0f) polygon else polygon.reversed()
        val positions=mutableListOf<Float>(); val uvs=mutableListOf<Float>(); val indices=mutableListOf<Int>()
        val half=depth/2f; val count=points.size
        for(z in listOf(-half,half)) points.forEach { (x,y)-> positions.addAll(listOf(x,y,z)) }
        for(i in 1 until count-1) indices.addAll(listOf(0,i+1,i, count,count+i,count+i+1))
        // Cap UVs correspond to the first 2*N vertices.
        val minX=points.minOf{it.first}; val maxX=points.maxOf{it.first}
        val minY=points.minOf{it.second}; val maxY=points.maxOf{it.second}
        repeat(2){ points.forEach{(x,y)->uvs.add((x-minX)/(maxX-minX).coerceAtLeast(1e-6f));uvs.add((y-minY)/(maxY-minY).coerceAtLeast(1e-6f))} }
        // Side vertices are independent UV islands, avoiding cap/side interpolation.
        for(i in 0 until count){
            val j=(i+1)%count; val base=positions.size/3
            val (ax,ay)=points[i]; val (bx,by)=points[j]
            positions.addAll(listOf(ax,ay,-half,bx,by,-half,ax,ay,half,bx,by,half))
            uvs.addAll(listOf(0f,0f,1f,0f,0f,1f,1f,1f))
            indices.addAll(listOf(base,base+1,base+2,base+1,base+3,base+2))
        }
        return withComputedNormals(MeshData(name=name,positions=positions,indices=indices,uvs=uvs),false)
    }

    /**
     * Generic closed-contour loft. Ordered sections scale and offset one convex
     * profile through depth, producing a watertight solid without object templates.
     */
    fun loft(name: String, profile: List<Pair<Float, Float>>, sections: List<List<Float>>): MeshData {
        require(profile.size >= 3 && profile.all { it.first.isFinite() && it.second.isFinite() }) {
            "Loft profile must contain at least three finite points"
        }
        require(isConvex(profile) && abs(signedArea(profile)) > 1e-6f) {
            "Loft requires a non-zero convex, non-self-intersecting profile"
        }
        require(sections.size in 2..64) { "Loft requires 2..64 sections" }
        require(sections.all { it.size >= 5 && it.take(5).all { value -> value.isFinite() } }) {
            "Each section must contain finite [z, scale_x, scale_y, offset_x, offset_y]"
        }
        require(sections.zipWithNext().all { (a, b) -> b[0] > a[0] }) {
            "Loft section Z coordinates must be strictly increasing"
        }
        require(sections.all { it[1] > 1e-5f && it[2] > 1e-5f }) { "Loft scales must be positive" }
        val points = if (signedArea(profile) > 0f) profile else profile.reversed()
        val positions = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        val indices = mutableListOf<Int>()
        val count = points.size
        sections.forEachIndexed { sectionIndex, section ->
            val (z, sx, sy, ox, oy) = section
            points.forEachIndexed { pointIndex, point ->
                positions.add(point.first * sx + ox)
                positions.add(point.second * sy + oy)
                positions.add(z)
                uvs.add(pointIndex.toFloat() / count)
                uvs.add(sectionIndex.toFloat() / (sections.size - 1))
            }
        }
        for (row in 0 until sections.lastIndex) {
            val lower = row * count
            val upper = lower + count
            for (point in 0 until count) {
                val next = (point + 1) % count
                val a = lower + point
                val b = lower + next
                val c = upper + point
                val d = upper + next
                indices.addAll(listOf(a, b, c, b, d, c))
            }
        }
        fun addCap(sectionIndex: Int, reverse: Boolean) {
            val section = sections[sectionIndex]
            val centerIndex = positions.size / 3
            val centerX = section[3] + points.map { it.first * section[1] }.average().toFloat()
            val centerY = section[4] + points.map { it.second * section[2] }.average().toFloat()
            positions.addAll(listOf(centerX, centerY, section[0]))
            uvs.add(0.5f); uvs.add(0.5f)
            val ringStart = sectionIndex * count
            for (point in 0 until count) {
                val next = (point + 1) % count
                if (reverse) indices.addAll(listOf(centerIndex, ringStart + next, ringStart + point))
                else indices.addAll(listOf(centerIndex, ringStart + point, ringStart + next))
            }
        }
        addCap(0, reverse = true)
        addCap(sections.lastIndex, reverse = false)
        require(positions.size / 3 <= MAX_VERTICES && indices.size <= MAX_INDICES) {
            "Loft exceeds editor mesh limits"
        }
        val mesh = withComputedNormals(
            MeshData(name = name, positions = positions, indices = indices, uvs = uvs),
            smooth = true
        )
        val quality = MeshQualityAnalyzer.inspect(mesh)
        require(quality.degenerateTriangles == 0 && quality.nonManifoldEdges == 0 &&
            quality.boundaryEdges == 0 && quality.normalOrientationErrors == 0) {
            "Loft generated invalid topology: ${quality.toJson()}"
        }
        return mesh
    }

    /** One Loop-style triangle split pass. Shared edge midpoints are cached to avoid cracks. */
    fun subdivide(mesh: MeshData): MeshData {
        require(mesh.validate().isEmpty()) { mesh.validate().joinToString("; ") }
        val p=mesh.positions.chunked(3).map{Vec3(it[0],it[1],it[2])}
        val uv=if(mesh.uvs.isEmpty()) List(p.size){0f to 0f} else mesh.uvs.chunked(2).map{it[0] to it[1]}
        val outP=p.toMutableList(); val outUv=uv.toMutableList(); val cache=HashMap<Long,Int>(); val outI=mutableListOf<Int>()
        fun midpoint(a:Int,b:Int):Int{
            val lo=minOf(a,b);val hi=maxOf(a,b);val key=(lo.toLong() shl 32) or hi.toLong()
            return cache.getOrPut(key){
                val id=outP.size;outP.add((p[a]+p[b])*0.5f)
                outUv.add((uv[a].first+uv[b].first)*0.5f to (uv[a].second+uv[b].second)*0.5f);id
            }
        }
        for(t in mesh.indices.indices step 3){
            val a=mesh.indices[t];val b=mesh.indices[t+1];val c=mesh.indices[t+2]
            val ab=midpoint(a,b);val bc=midpoint(b,c);val ca=midpoint(c,a)
            outI.addAll(listOf(a,ab,ca,ab,b,bc,ca,bc,c,ab,bc,ca))
        }
        require(outP.size<=MAX_VERTICES && outI.size<=MAX_INDICES) { "Subdivision exceeds editor mesh limits" }
        return withComputedNormals(MeshData(name=mesh.name,positions=outP.flatMap{it.floats()},indices=outI,uvs=outUv.flatMap{listOf(it.first,it.second)}),true)
    }

    /** Cylindrical UV projection for arbitrary meshes; seams are kept at U=0/1. */
    fun withCylindricalUv(mesh: MeshData): MeshData {
        val positions = mesh.positions
        val vertexCount = mesh.vertexCount
        if (vertexCount == 0) return mesh.copy(uvs = emptyList())
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var offset = 1
        while (offset < positions.size) {
            val y = positions[offset]
            minY = minOf(minY, y)
            maxY = maxOf(maxY, y)
            offset += 3
        }
        val height = (maxY - minY).coerceAtLeast(1e-6f)
        val uvs = ArrayList<Float>(vertexCount * 2)
        offset = 0
        while (offset + 2 < positions.size) {
            val x = positions[offset]
            val y = positions[offset + 1]
            val z = positions[offset + 2]
            val u = (atan2(z, x) / (2f * PI.toFloat()) + 1f) % 1f
            uvs.add(u)
            uvs.add((y - minY) / height)
            offset += 3
        }
        return mesh.copy(uvs = uvs)
    }

    fun withComputedNormals(mesh: MeshData, smooth: Boolean): MeshData {
        val vertexCount = mesh.vertexCount
        val sumX = FloatArray(vertexCount)
        val sumY = FloatArray(vertexCount)
        val sumZ = FloatArray(vertexCount)
        val positions = mesh.positions
        val indices = mesh.indices
        for (i in indices.indices step 3) {
            val a = indices[i]
            val b = indices[i + 1]
            val c = indices[i + 2]
            val pa = a * 3
            val pb = b * 3
            val pc = c * 3
            val abx = positions[pb] - positions[pa]
            val aby = positions[pb + 1] - positions[pa + 1]
            val abz = positions[pb + 2] - positions[pa + 2]
            val acx = positions[pc] - positions[pa]
            val acy = positions[pc + 1] - positions[pa + 1]
            val acz = positions[pc + 2] - positions[pa + 2]
            var nx = aby * acz - abz * acy
            var ny = abz * acx - abx * acz
            var nz = abx * acy - aby * acx
            val length = sqrt(nx * nx + ny * ny + nz * nz)
            if (length > 1e-8f) {
                val inverseLength = 1f / length
                nx *= inverseLength; ny *= inverseLength; nz *= inverseLength
            } else {
                nx = 0f; ny = 1f; nz = 0f
            }
            if (smooth) {
                sumX[a] += nx; sumY[a] += ny; sumZ[a] += nz
                sumX[b] += nx; sumY[b] += ny; sumZ[b] += nz
                sumX[c] += nx; sumY[c] += ny; sumZ[c] += nz
            } else {
                sumX[a] = nx; sumY[a] = ny; sumZ[a] = nz
                sumX[b] = nx; sumY[b] = ny; sumZ[b] = nz
                sumX[c] = nx; sumY[c] = ny; sumZ[c] = nz
            }
        }
        val normals = ArrayList<Float>(vertexCount * 3)
        for (vertex in 0 until vertexCount) {
            var nx = sumX[vertex]
            var ny = sumY[vertex]
            var nz = sumZ[vertex]
            val length = sqrt(nx * nx + ny * ny + nz * nz)
            if (length > 1e-8f) {
                val inverseLength = 1f / length
                nx *= inverseLength; ny *= inverseLength; nz *= inverseLength
            } else {
                nx = 0f; ny = 1f; nz = 0f
            }
            normals.add(nx); normals.add(ny); normals.add(nz)
        }
        return mesh.copy(normals = normals)
    }

    private fun signedArea(p:List<Pair<Float,Float>>):Float {
        var a=0f;for(i in p.indices){val q=p[(i+1)%p.size];a+=p[i].first*q.second-q.first*p[i].second};return a*0.5f
    }
    private fun isConvex(p:List<Pair<Float,Float>>):Boolean {
        var sign=0
        for(i in p.indices){
            val a=p[i];val b=p[(i+1)%p.size];val c=p[(i+2)%p.size]
            val cross=(b.first-a.first)*(c.second-b.second)-(b.second-a.second)*(c.first-b.first)
            if(abs(cross)<1e-7f)continue
            val s=if(cross>0)1 else -1
            if(sign!=0&&s!=sign)return false
            sign=s
        }
        return sign!=0
    }
}

/** Geometric diagnostics that complement structural MeshData validation. */
data class MeshQualityReport(
    val vertexCount:Int,val triangleCount:Int,val degenerateTriangles:Int,
    val boundaryEdges:Int,val nonManifoldEdges:Int,val surfaceArea:Float,
    val boundsMin:List<Float>,val boundsMax:List<Float>,
    val normalOrientationErrors:Int = 0
) {
    val isUsable:Boolean get()=triangleCount>0 && degenerateTriangles==0 && nonManifoldEdges==0 && normalOrientationErrors==0
    fun toJson()=JSONObject().put("vertices",vertexCount).put("triangles",triangleCount)
        .put("degenerateTriangles",degenerateTriangles).put("boundaryEdges",boundaryEdges)
        .put("nonManifoldEdges",nonManifoldEdges).put("normalOrientationErrors",normalOrientationErrors)
        .put("surfaceArea",surfaceArea)
        .put("boundsMin",JSONArray(boundsMin)).put("boundsMax",JSONArray(boundsMax)).put("usable",isUsable)
}

object MeshQualityAnalyzer {
    fun inspect(mesh:MeshData):MeshQualityReport {
        require(mesh.validate().isEmpty()){mesh.validate().joinToString("; ")}
        val p=mesh.positions.chunked(3)
        val min=listOf(0,1,2).map{axis->p.minOf{it[axis]}}
        val max=listOf(0,1,2).map{axis->p.maxOf{it[axis]}}
        val edges=HashMap<Long,Int>();var degenerate=0;var area=0f;var normalOrientationErrors=0
        // UV seams and hard-normal boundaries intentionally duplicate vertices at the
        // same position. Topological edge counting must weld those positions virtually,
        // without changing the render mesh or its UV/normal splits.
        val extent = sqrt(
            (max[0]-min[0])*(max[0]-min[0]) +
            (max[1]-min[1])*(max[1]-min[1]) +
            (max[2]-min[2])*(max[2]-min[2])
        )
        val weldEpsilon = maxOf(1e-6f, extent * 1e-6f)
        data class PositionKey(val x:Long,val y:Long,val z:Long)
        val weldedVertexIds = HashMap<PositionKey,Int>()
        val canonical = IntArray(p.size)
        for(index in p.indices){
            val v=p[index]
            val key=PositionKey(
                kotlin.math.round(v[0]/weldEpsilon).toLong(),
                kotlin.math.round(v[1]/weldEpsilon).toLong(),
                kotlin.math.round(v[2]/weldEpsilon).toLong()
            )
            canonical[index]=weldedVertexIds.getOrPut(key){weldedVertexIds.size}
        }
        fun edge(a:Int,b:Int){
            val ca=canonical[a];val cb=canonical[b]
            val lo=minOf(ca,cb);val hi=maxOf(ca,cb)
            val k=(lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL)
            edges[k]=(edges[k]?:0)+1
        }
        for(i in mesh.indices.indices step 3){
            val a=mesh.indices[i];val b=mesh.indices[i+1];val c=mesh.indices[i+2]
            val ab=Vec(p[b])-Vec(p[a]);val ac=Vec(p[c])-Vec(p[a])
            val cross=ab.cross(ac);val twice=cross.length()
            if(twice<1e-8f)degenerate++ else {
                area+=twice*0.5f
                if(mesh.normals.size==mesh.positions.size) {
                    val averageNormal = Vec(mesh.normals[a*3],mesh.normals[a*3+1],mesh.normals[a*3+2]) +
                        Vec(mesh.normals[b*3],mesh.normals[b*3+1],mesh.normals[b*3+2]) +
                        Vec(mesh.normals[c*3],mesh.normals[c*3+1],mesh.normals[c*3+2])
                    if(cross.dot(averageNormal)<-1e-8f) normalOrientationErrors++
                }
            }
            edge(a,b);edge(b,c);edge(c,a)
        }
        return MeshQualityReport(p.size,mesh.triangleCount,degenerate,edges.values.count{it==1},edges.values.count{it>2},area,min,max,normalOrientationErrors)
    }
    private data class Vec(val x:Float,val y:Float,val z:Float){
        constructor(v:List<Float>):this(v[0],v[1],v[2])
        operator fun minus(b:Vec)=Vec(x-b.x,y-b.y,z-b.z)
        operator fun plus(b:Vec)=Vec(x+b.x,y+b.y,z+b.z)
        fun dot(b:Vec)=x*b.x+y*b.y+z*b.z
        fun cross(b:Vec)=Vec(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x)
        fun length()=sqrt(x*x+y*y+z*z)
    }
}
