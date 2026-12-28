#version 450
// Soft round froth: radial falloff plus hash breakup so splashes read as foam, not sprites.
layout(location = 0) in vec3 vColor;
layout(location = 1) in vec3 vUv;
layout(location = 0) out vec4 outColor;
void main() {
    float d = length(vUv.xy);
    float soft = smoothstep(1.0, 0.25, d);
    float n = fract(sin(dot(vUv.xy, vec2(12.9898, 78.233))) * 43758.5453);
    float a = vUv.z * soft * (0.7 + 0.3 * n);
    if (a < 0.02) discard;
    outColor = vec4(vColor, a);
}
