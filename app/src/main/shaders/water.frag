#version 450
// Ella Engine water fragment shader. Stylized Dishonored-like water: Fresnel sky reflection,
// concentrated warm sun glint, crest foam, horizon fog and painterly banding.
layout(location = 0) in vec3 vWorld;
layout(location = 1) in vec3 vNormal;
layout(location = 2) in float vCrest;
layout(location = 0) out vec4 outColor;
layout(set = 0, binding = 0) uniform WaterUBO {
    mat4 viewProj;
    vec4 camPos;
    vec4 sunDir;
    float time;
    float level;
    vec2 gridOrigin;
    float seaState;
    float tsunami;
    float tsunamiCenter;
    vec4 raftInfluence;
} u;

const vec3 HORIZON = vec3(0.62, 0.74, 0.74);
const vec3 ZENITH  = vec3(0.78, 0.87, 0.87);
const vec3 DEEP    = vec3(0.050, 0.160, 0.180);
const vec3 SHALLOW = vec3(0.130, 0.300, 0.300);
const vec3 FOAM    = vec3(0.84, 0.90, 0.89);
const vec3 SUNCOL  = vec3(1.00, 0.92, 0.76);

vec3 sky(vec3 d) {
    float ty = clamp(d.y, 0.0, 1.0);
    vec3 col = mix(HORIZON, ZENITH, pow(ty, 0.5));
    float sd = clamp(dot(d, u.sunDir.xyz), 0.0, 1.0);
    col += SUNCOL * pow(sd, 90.0) * 0.5 + SUNCOL * pow(sd, 8.0) * 0.08;
    return col;
}

void main() {
    vec3 V = normalize(u.camPos.xyz - vWorld);
    float dist = length(u.camPos.xyz - vWorld);
    // Distance LOD: calm far water (painterly), keep near detail.
    float lod = clamp((dist - 8.0) / 30.0, 0.0, 0.85);
    vec3 N = normalize(mix(vNormal, vec3(0.0, 1.0, 0.0), lod));
    float NdV = clamp(dot(N, V), 0.0, 1.0);
    float F = min(0.02 + 0.98 * pow(1.0 - NdV, 5.0), 0.85);
    vec3 R = reflect(-V, N);
    vec3 refl = sky(R) * 0.8 + vec3(0.10, 0.22, 0.24) * 0.2;
    float depthmix = clamp(1.0 - dist / 45.0, 0.0, 1.0);
    vec3 body = mix(DEEP, SHALLOW, depthmix * 0.5);
    vec3 H = normalize(V + u.sunDir.xyz);
    float specfade = 1.0 - clamp(dist / 40.0, 0.0, 1.0) * 0.8;
    float spec = pow(clamp(dot(N, H), 0.0, 1.0), 240.0) * 0.7 * specfade;
    float fade0 = 1.0 - clamp((dist - 6.0) / 25.0, 0.0, 0.9);
    float crest = clamp((vCrest - 0.05) / 0.06, 0.0, 1.0) * fade0;
    float steep = clamp((0.80 - N.y) / 0.30, 0.0, 1.0);
    float foam = clamp(crest * 0.5 + steep * 0.25, 0.0, 1.0) * mix(0.45, 1.0, u.seaState);
    vec3 col = mix(body, refl, F);
    col += SUNCOL * spec;
    col = mix(col, FOAM, foam * 0.5);
    float fog = 1.0 - exp(-dist * 0.022);
    col = mix(col, HORIZON, fog);
    float streak = (sin(vWorld.z * 3.0 + sin(vWorld.x * 1.7) * 2.0) * 0.5 + 0.5) * 0.05 * fade0;
    col += streak * (1.0 - fog);
    col = floor(col * 22.0) / 22.0 + 0.5 / 22.0;   // painterly banding
    col = pow(clamp(col, 0.0, 1.0), vec3(1.0 / 1.9));
    outColor = vec4(col, 1.0);
}
