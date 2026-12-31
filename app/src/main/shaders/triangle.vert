#version 450
layout(location = 0) in vec3 inPosition;
layout(location = 1) in vec3 inColor;
layout(location = 2) in vec3 inUvData;
layout(location = 0) out vec3 vertexColor;
layout(location = 1) out vec3 uvData;

layout(push_constant) uniform CameraPushConstants {
    vec4 cameraPositionAspect;
    vec4 cameraRotation;
} camera;

void main() {
    vec3 relative = inPosition - camera.cameraPositionAspect.xyz;
    float cy = cos(camera.cameraRotation.x);
    float sy = sin(camera.cameraRotation.x);
    float cp = cos(camera.cameraRotation.y);
    float sp = sin(camera.cameraRotation.y);

    float rotatedX = relative.x * cy - relative.z * sy;
    float rotatedZ = relative.x * sy + relative.z * cy;
    float rotatedY = relative.y * cp - rotatedZ * sp;
    float depth = -(relative.y * sp + rotatedZ * cp);

    const float nearPlane = 0.12;
    const float farPlane = 500.0;
    float clipZ = farPlane / (farPlane - nearPlane) * depth
        - farPlane * nearPlane / (farPlane - nearPlane);
    float aspect = max(camera.cameraPositionAspect.w, 0.01);
    gl_Position = vec4(rotatedX * 1.55 / aspect, -rotatedY * 1.55, clipZ, depth);
    vertexColor = inColor;
    uvData = inUvData;
}
