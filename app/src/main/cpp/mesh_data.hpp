#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <map>
#include <string>
#include <vector>

namespace ashen::mesh {

struct Vec2 { float x = 0.0f, y = 0.0f; };
struct Vec3 { float x = 0.0f, y = 0.0f, z = 0.0f; };

struct Vertex {
    Vec3 position;
    Vec3 normal;
    Vec2 uv;
    std::uint32_t materialId = 0;
};

struct Submesh {
    std::uint32_t firstIndex = 0;
    std::uint32_t indexCount = 0;
    std::uint32_t materialId = 0;
};

struct MeshData {
    std::string stableId;
    std::vector<Vertex> vertices;
    std::vector<std::uint32_t> indices;
    std::vector<Submesh> submeshes;

    bool validate(std::string* reason = nullptr) const {
        const auto fail = [&](const char* message) {
            if (reason) *reason = message;
            return false;
        };
        if (stableId.empty()) return fail("mesh stableId is empty");
        if (vertices.empty()) return fail("mesh has no vertices");
        if (indices.empty() || indices.size() % 3 != 0) return fail("index count must be a non-zero multiple of three");
        if (submeshes.empty()) return fail("mesh has no material submeshes");
        for (const auto& vertex : vertices) {
            const float values[] = {vertex.position.x, vertex.position.y, vertex.position.z,
                                    vertex.normal.x, vertex.normal.y, vertex.normal.z,
                                    vertex.uv.x, vertex.uv.y};
            for (float value : values) if (!std::isfinite(value)) return fail("mesh contains a non-finite vertex attribute");
            const float normalLength = vertex.normal.x * vertex.normal.x +
                                      vertex.normal.y * vertex.normal.y +
                                      vertex.normal.z * vertex.normal.z;
            if (normalLength < 0.5f || normalLength > 1.5f) return fail("mesh contains a non-normalized normal");
        }
        for (std::uint32_t index : indices) if (index >= vertices.size()) return fail("mesh index is out of range");
        std::uint32_t expectedFirst = 0;
        for (const auto& submesh : submeshes) {
            if (submesh.firstIndex != expectedFirst || submesh.indexCount == 0 || submesh.indexCount % 3 != 0)
                return fail("submesh ranges must be contiguous non-empty triangle ranges");
            if (static_cast<std::uint64_t>(submesh.firstIndex) + submesh.indexCount > indices.size())
                return fail("submesh range exceeds index buffer");
            expectedFirst += submesh.indexCount;
        }
        if (expectedFirst != indices.size()) return fail("submeshes do not cover the complete index buffer");
        if (reason) reason->clear();
        return true;
    }

    template <typename Triangle>
    static MeshData fromTriangleSoup(const std::string& id, const std::vector<Triangle>& triangles) {
        MeshData mesh;
        mesh.stableId = id;
        using Key = std::array<std::int64_t, 9>;
        std::map<Key, std::uint32_t> vertexLookup;
        std::map<std::uint32_t, std::vector<std::uint32_t>> materialIndices;
        const auto quantize = [](float value) { return static_cast<std::int64_t>(std::llround(value * 1000000.0)); };

        for (std::size_t triangleIndex = 0; triangleIndex < triangles.size(); ++triangleIndex) {
            const auto& triangle = triangles[triangleIndex];
            const Vec3 a{triangle[0][0], triangle[0][1], triangle[0][2]};
            const Vec3 b{triangle[1][0], triangle[1][1], triangle[1][2]};
            const Vec3 c{triangle[2][0], triangle[2][1], triangle[2][2]};
            const Vec3 ab{b.x-a.x, b.y-a.y, b.z-a.z};
            const Vec3 ac{c.x-a.x, c.y-a.y, c.z-a.z};
            Vec3 normal{ab.y*ac.z-ab.z*ac.y, ab.z*ac.x-ab.x*ac.z, ab.x*ac.y-ab.y*ac.x};
            const float length = std::sqrt(normal.x*normal.x + normal.y*normal.y + normal.z*normal.z);
            if (length > 1.0e-8f) { normal.x/=length; normal.y/=length; normal.z/=length; }
            else normal = {0.0f, 1.0f, 0.0f};

            const std::uint32_t materialId = static_cast<std::uint32_t>(triangleIndex % 6);
            auto addVertex = [&](const Vec3& position) {
                const Vec2 uv{position.x * 0.5f + 0.5f, position.z * 0.5f + 0.5f};
                const Key key{quantize(position.x), quantize(position.y), quantize(position.z),
                              quantize(normal.x), quantize(normal.y), quantize(normal.z),
                              quantize(uv.x), quantize(uv.y), static_cast<std::int64_t>(materialId)};
                const auto found = vertexLookup.find(key);
                if (found != vertexLookup.end()) return found->second;
                const auto index = static_cast<std::uint32_t>(mesh.vertices.size());
                mesh.vertices.push_back({position, normal, uv, materialId});
                vertexLookup.emplace(key, index);
                return index;
            };
            auto& destination = materialIndices[materialId];
            destination.push_back(addVertex(a));
            destination.push_back(addVertex(b));
            destination.push_back(addVertex(c));
        }

        for (const auto& material : materialIndices) {
            if (material.second.empty()) continue;
            const auto first = static_cast<std::uint32_t>(mesh.indices.size());
            mesh.indices.insert(mesh.indices.end(), material.second.begin(), material.second.end());
            mesh.submeshes.push_back({first, static_cast<std::uint32_t>(material.second.size()), material.first});
        }
        return mesh;
    }
};

} // namespace ashen::mesh
