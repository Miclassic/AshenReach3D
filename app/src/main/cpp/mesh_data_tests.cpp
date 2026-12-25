#include "mesh_data.hpp"

#include <cassert>
#include <string>
#include <vector>

int main() {
    using Triangle = std::array<std::array<float, 3>, 3>;
    const Triangle triangle{{{{0.0f, 0.0f, 0.0f}},
                             {{1.0f, 0.0f, 0.0f}},
                             {{0.0f, 0.0f, 1.0f}}}};
    std::vector<Triangle> source(7, triangle);

    auto mesh = ashen::mesh::MeshData::fromTriangleSoup("test/reused-triangle", source);
    std::string reason;
    assert(mesh.validate(&reason));
    assert(reason.empty());
    assert(mesh.stableId == "test/reused-triangle");
    assert(mesh.indices.size() == 21);
    assert(mesh.submeshes.size() == 6);
    // The first and seventh triangles share material slot zero and reuse vertices.
    assert(mesh.vertices.size() == 18);

    auto broken = mesh;
    broken.indices.front() = static_cast<std::uint32_t>(broken.vertices.size());
    assert(!broken.validate(&reason));
    assert(reason == "mesh index is out of range");

    auto empty = ashen::mesh::MeshData{};
    assert(!empty.validate(&reason));
    assert(reason == "mesh stableId is empty");
    return 0;
}
