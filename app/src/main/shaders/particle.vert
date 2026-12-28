#version 450
// Foam/spray particles: positions are pre-projected on CPU like the scene pipeline;
// uvData carries the billboard corner (-1..1) and per-particle alpha.
layout(location = 0) in vec3 inPosition;
layout(location = 1) in vec3 inColor;
layout(location = 2) in vec3 inUvData;
layout(location = 0) out vec3 vColor;
layout(location = 1) out vec3 vUv;
void main() {
    gl_Position = vec4(inPosition, 1.0);
    vColor = inColor;
    vUv = inUvData;
}
