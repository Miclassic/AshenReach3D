#version 450
layout(set = 0, binding = 0) uniform sampler2D materialTexture;
layout(location = 0) in vec3 vertexColor;
layout(location = 1) in vec3 uvData;
layout(location = 0) out vec4 outColor;
void main() {
    vec3 shadedColor = vertexColor;
    if (uvData.z > 1.5) {
        shadedColor *= texture(materialTexture, uvData.xy).rgb;
    }
    }
    outColor = vec4(shadedColor, 1.0);
}
