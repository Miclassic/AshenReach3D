#version 450
// Ella Engine water vertex shader. Summed sine swells + analytic central-difference normal.
// seaState scales swell amplitude/speed from glassy calm to storm; tsunami adds a travelling
// giant ridge with a leading trough (water recedes before the wave, Miller-planet style).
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
    float seaState;   // 0 = calm glass, 1 = storm
    float tsunami;    // travelling ridge height in metres, 0 = off
    float tsunamiCenter; // ridge position along the travel axis, driven by the tide cycle
    vec4 raftInfluence;  // xy raft centre, z radius, w displacement strength
} u;

// (dir.x, dir.z, amplitude, wavelength); speeds are commensurate for a clean 4 s loop.
const vec4 W0 = vec4(0.958, 0.287, 0.070, 1.80);
const vec4 W1 = vec4(0.573, 0.819, 0.050, 1.00);
const vec4 W2 = vec4(-0.371, 0.928, 0.030, 0.55);
const vec4 W3 = vec4(0.857, -0.514, 0.010, 0.32);
const vec4 W4 = vec4(0.196, 0.981, 0.004, 0.18);

// Keep these environment constants in sync with WaterMath.kt (checked in CI).
const vec2 TSUNAMI_DIRECTION = vec2(0.92, 0.39);
const float TSUNAMI_RIDGE_WIDTH = 26.0;
const float TSUNAMI_TROUGH_WIDTH = 30.0;
const float TSUNAMI_TROUGH_AHEAD = 45.0;
const float TSUNAMI_TRAIN_SPAN = 240.0;

float waveH(vec2 p, vec4 w, float t, float speed, float amp) {
    float k = 6.2831853 / w.w;
    float th = k * dot(w.xy, p) - speed * t;
    return w.z * amp * sin(th);
}

float sumH(vec2 p, float t, float fade, float amp, float spd) {
    return waveH(p, W0, t, 4.712 * spd, amp) + waveH(p, W1, t, 6.283 * spd, amp)
         + waveH(p, W2, t, 7.854 * spd, amp) + waveH(p, W3, t, 9.425 * spd, amp * fade)
         + waveH(p, W4, t, 12.566 * spd, amp * fade);
}

float tsunamiH(vec2 p) {
    if (u.tsunami <= 0.0) return 0.0;
    float s = dot(p, TSUNAMI_DIRECTION);
    // Periodic train of ridges: as one leaves the domain the next enters, so the
    // travelling wave never pops; the trough sits ahead of the crest (water recedes first).
    float h = 0.0;
    for (int k = -1; k <= 1; ++k) {
        float c = u.tsunamiCenter + float(k) * TSUNAMI_TRAIN_SPAN;
        float ridge = exp(-pow((s - c) / TSUNAMI_RIDGE_WIDTH, 2.0));
        float trough = exp(-pow((s - c - TSUNAMI_TROUGH_AHEAD) / TSUNAMI_TROUGH_WIDTH, 2.0));
        h += ridge - 0.25 * trough;
    }
    return u.tsunami * h;
}

float totalH(vec2 p, float t, float fade, float amp, float spd) {
    float h = sumH(p, t, fade, amp, spd) + tsunamiH(p);
    // Render-only hull depression. Gameplay WaterSample deliberately excludes this modifier.
    float d = length(p - u.raftInfluence.xy);
    h -= u.raftInfluence.w * exp(-pow(d / max(u.raftInfluence.z, 0.1), 2.0));
    return h;
}

void main() {
    vec2 p = inPos.xz + u.gridOrigin;
    float t = u.time;
    float dist = length(u.camPos.xyz - vec3(p.x, u.level, p.y));
    // Render-only LOD: physical WaterMath uses full detail; near-field parity is exact at fade=1.
    // Distant visual water intentionally suppresses the two shortest ripples to avoid aliasing.
    float fade = 1.0 - clamp((dist - 6.0) / 25.0, 0.0, 0.9);
    float amp = u.seaState * 3.0;
    float spd = mix(0.6, 1.5, u.seaState);
    float h = totalH(p, t, fade, amp, spd);
    float e = 0.02;
    float hx = totalH(p + vec2(e, 0.0), t, fade, amp, spd) - totalH(p - vec2(e, 0.0), t, fade, amp, spd);
    float hz = totalH(p + vec2(0.0, e), t, fade, amp, spd) - totalH(p - vec2(0.0, e), t, fade, amp, spd);
    vec3 n = normalize(vec3(-hx / (2.0 * e), 1.0, -hz / (2.0 * e)));
    vec3 world = vec3(p.x, h + u.level, p.y);
    vWorld = world;
    vNormal = n;
    vCrest = h;
    gl_Position = u.viewProj * vec4(world, 1.0);
}
