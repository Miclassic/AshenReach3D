#version 450
// Ella Engine water vertex shader. Summed sine swells + analytic central-difference normal.
// Dedicated water pipeline: static camera-centred XZ grid, world position from UBO origin.
layout(location = 0) in vec3 inPos;
layout(location = 0) out vec3 vWorld;
layout(location = 1) out vec3 vNormal;
layout(location = 2) out float vCrest;
layout(set = 0, binding = 0) uniform WaterUBO {
    mat4 viewProj;
    vec4 camPos;      // xyz camera
    vec4 sunDir;      // xyz normalized sun
    float time;
    float level;      // water surface height in world metres
    vec2 gridOrigin;  // camera-centred grid offset in XZ
} u;

// (dir.x, dir.z, amplitude, wavelength); speeds are commensurate for a clean 4 s loop.
const vec4 W0 = vec4(0.958, 0.287, 0.070, 1.80);
const vec4 W1 = vec4(0.573, 0.819, 0.050, 1.00);
const vec4 W2 = vec4(-0.371, 0.928, 0.030, 0.55);
const vec4 W3 = vec4(0.857, -0.514, 0.010, 0.32);
const vec4 W4 = vec4(0.196, 0.981, 0.004, 0.18);

float waveH(vec2 p, vec4 w, float t, float speed, float ampScale) {
    float k = 6.2831853 / w.w;
    float th = k * dot(w.xy, p) - speed * t;
    return w.z * ampScale * sin(th);
}

float sumH(vec2 p, float t, float fade) {
    return waveH(p, W0, t, 4.712, 1.0) + waveH(p, W1, t, 6.283, 1.0) + waveH(p, W2, t, 7.854, 1.0)
         + waveH(p, W3, t, 9.425, fade) + waveH(p, W4, t, 12.566, fade);
}

void main() {
    vec2 p = inPos.xz + u.gridOrigin;
    float t = u.time;
    float dist = length(u.camPos.xyz - vec3(p.x, u.level, p.y));
    // Amplitude LOD: suppress sub-pixel detail waves with distance, as in the reference render.
    float fade = 1.0 - clamp((dist - 6.0) / 25.0, 0.0, 0.9);
    float h = sumH(p, t, fade);
    float e = 0.02;
    float hx = sumH(p + vec2(e, 0.0), t, fade) - sumH(p - vec2(e, 0.0), t, fade);
    float hz = sumH(p + vec2(0.0, e), t, fade) - sumH(p - vec2(0.0, e), t, fade);
    vec3 n = normalize(vec3(-hx / (2.0 * e), 1.0, -hz / (2.0 * e)));
    vec3 world = vec3(p.x, h + u.level, p.y);
    vWorld = world;
    vNormal = n;
    vCrest = h;
    gl_Position = u.viewProj * vec4(world, 1.0);
}
