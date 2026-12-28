#include <jni.h>
#include <android/native_window_jni.h>
#include <android/log.h>

// Enable the Android WSI declarations before Vulkan headers are included.
#ifndef VK_USE_PLATFORM_ANDROID_KHR
#define VK_USE_PLATFORM_ANDROID_KHR 1
#endif
#include <vulkan/vulkan.h>
#include "shaders_spv.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <iterator>
#include <mutex>
#include <memory>
#include <sstream>
#include <string>
#include <utility>
#include <vector>
#include <unordered_map>

namespace {
struct GpuTexture {
    VkImage image = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    VkImageView view = VK_NULL_HANDLE;
    VkDescriptorSet descriptor = VK_NULL_HANDLE;
    const std::vector<uint8_t>* source = nullptr;
    int width = 0;
    int height = 0;
};
struct Renderer {
    ANativeWindow* window = nullptr;
    VkInstance instance = VK_NULL_HANDLE;
    VkSurfaceKHR surface = VK_NULL_HANDLE;
    VkPhysicalDevice physical = VK_NULL_HANDLE;
    VkDevice device = VK_NULL_HANDLE;
    uint32_t queueFamily = UINT32_MAX;
    VkQueue queue = VK_NULL_HANDLE;
    VkSwapchainKHR swapchain = VK_NULL_HANDLE;
    VkFormat format = VK_FORMAT_UNDEFINED;
    VkExtent2D extent{};
    VkRenderPass renderPass = VK_NULL_HANDLE;
    VkPipelineLayout pipelineLayout = VK_NULL_HANDLE;
    VkPipeline pipeline = VK_NULL_HANDLE;
    VkDescriptorSetLayout textureSetLayout = VK_NULL_HANDLE;
    VkDescriptorPool textureDescriptorPool = VK_NULL_HANDLE;
    VkSampler textureSampler = VK_NULL_HANDLE;
    GpuTexture fallbackTexture;
    std::unordered_map<int, GpuTexture> textures;
    VkBuffer vertexBuffer = VK_NULL_HANDLE;
    VkDeviceMemory vertexMemory = VK_NULL_HANDLE;
    VkDescriptorSetLayout waterSetLayout = VK_NULL_HANDLE;
    VkPipelineLayout waterPipelineLayout = VK_NULL_HANDLE;
    VkPipeline waterPipeline = VK_NULL_HANDLE;
    VkPipelineLayout particlePipelineLayout = VK_NULL_HANDLE;
    VkPipeline particlePipeline = VK_NULL_HANDLE;
    VkDescriptorPool waterDescriptorPool = VK_NULL_HANDLE;
    VkDescriptorSet waterDescriptorSet = VK_NULL_HANDLE;
    VkBuffer waterVertexBuffer = VK_NULL_HANDLE;
    VkDeviceMemory waterVertexMemory = VK_NULL_HANDLE;
    VkBuffer waterIndexBuffer = VK_NULL_HANDLE;
    VkDeviceMemory waterIndexMemory = VK_NULL_HANDLE;
    VkBuffer waterUniformBuffer = VK_NULL_HANDLE;
    VkDeviceMemory waterUniformMemory = VK_NULL_HANDLE;
    uint32_t waterIndexCount = 0;
    std::vector<VkImage> depthImages;
    std::vector<VkDeviceMemory> depthMemories;
    std::vector<VkImageView> depthViews;
    std::vector<VkImageView> views;
    std::vector<VkFramebuffer> framebuffers;
    VkCommandPool commandPool = VK_NULL_HANDLE;
    std::vector<VkCommandBuffer> commands;
    VkSemaphore acquired = VK_NULL_HANDLE;
    std::vector<VkSemaphore> rendered;
    VkFence fence = VK_NULL_HANDLE;
};

bool ok(VkResult r) { return r == VK_SUCCESS; }
Renderer g_renderer;
std::mutex g_statusMutex;
std::string g_status = "Ожидание Vulkan";
void setStatus(const std::string& value) {
    std::lock_guard<std::mutex> lock(g_statusMutex);
    if (g_status != value) {
        g_status = value;
        __android_log_print(ANDROID_LOG_INFO, "EllaVulkan", "%s", value.c_str());
    }
}

void destroyGpuTexture(Renderer& r, GpuTexture& texture) {
    if (texture.descriptor && r.textureDescriptorPool)
        vkFreeDescriptorSets(r.device, r.textureDescriptorPool, 1, &texture.descriptor);
    if (texture.view) vkDestroyImageView(r.device, texture.view, nullptr);
    if (texture.image) vkDestroyImage(r.device, texture.image, nullptr);
    if (texture.memory) vkFreeMemory(r.device, texture.memory, nullptr);
    texture = GpuTexture{};
}
void destroyWaterResources(Renderer& r) {
    if (r.particlePipeline) vkDestroyPipeline(r.device, r.particlePipeline, nullptr);
    r.particlePipeline = VK_NULL_HANDLE;
    if (r.particlePipelineLayout) vkDestroyPipelineLayout(r.device, r.particlePipelineLayout, nullptr);
    r.particlePipelineLayout = VK_NULL_HANDLE;
    if (r.waterPipeline) vkDestroyPipeline(r.device, r.waterPipeline, nullptr);
    r.waterPipeline = VK_NULL_HANDLE;
    if (r.waterPipelineLayout) vkDestroyPipelineLayout(r.device, r.waterPipelineLayout, nullptr);
    r.waterPipelineLayout = VK_NULL_HANDLE;
    if (r.waterDescriptorPool) vkDestroyDescriptorPool(r.device, r.waterDescriptorPool, nullptr);
    r.waterDescriptorPool = VK_NULL_HANDLE;
    r.waterDescriptorSet = VK_NULL_HANDLE;
    if (r.waterSetLayout) vkDestroyDescriptorSetLayout(r.device, r.waterSetLayout, nullptr);
    r.waterSetLayout = VK_NULL_HANDLE;
    if (r.waterVertexBuffer) vkDestroyBuffer(r.device, r.waterVertexBuffer, nullptr);
    r.waterVertexBuffer = VK_NULL_HANDLE;
    if (r.waterVertexMemory) vkFreeMemory(r.device, r.waterVertexMemory, nullptr);
    r.waterVertexMemory = VK_NULL_HANDLE;
    if (r.waterIndexBuffer) vkDestroyBuffer(r.device, r.waterIndexBuffer, nullptr);
    r.waterIndexBuffer = VK_NULL_HANDLE;
    if (r.waterIndexMemory) vkFreeMemory(r.device, r.waterIndexMemory, nullptr);
    r.waterIndexMemory = VK_NULL_HANDLE;
    if (r.waterUniformBuffer) vkDestroyBuffer(r.device, r.waterUniformBuffer, nullptr);
    r.waterUniformBuffer = VK_NULL_HANDLE;
    if (r.waterUniformMemory) vkFreeMemory(r.device, r.waterUniformMemory, nullptr);
    r.waterUniformMemory = VK_NULL_HANDLE;
    r.waterIndexCount = 0;
}
void destroySwapchain(Renderer& r) {
    if (r.device == VK_NULL_HANDLE) return;
    if (r.fence) vkDeviceWaitIdle(r.device);
    for (auto fb : r.framebuffers) vkDestroyFramebuffer(r.device, fb, nullptr);
    r.framebuffers.clear();
    for (auto view : r.views) vkDestroyImageView(r.device, view, nullptr);
    r.views.clear();
    for (auto v : r.depthViews) if (v) vkDestroyImageView(r.device, v, nullptr);
    r.depthViews.clear();
    for (auto i : r.depthImages) if (i) vkDestroyImage(r.device, i, nullptr);
    r.depthImages.clear();
    for (auto m : r.depthMemories) if (m) vkFreeMemory(r.device, m, nullptr);
    r.depthMemories.clear();
    if (r.device) vkDeviceWaitIdle(r.device);
    for (auto& entry : r.textures) destroyGpuTexture(r, entry.second);
    r.textures.clear();
    destroyGpuTexture(r, r.fallbackTexture);
    if (r.textureSampler) vkDestroySampler(r.device, r.textureSampler, nullptr);
    r.textureSampler = VK_NULL_HANDLE;
    if (r.textureDescriptorPool) vkDestroyDescriptorPool(r.device, r.textureDescriptorPool, nullptr);
    r.textureDescriptorPool = VK_NULL_HANDLE;
    destroyWaterResources(r);
    if (r.pipeline) vkDestroyPipeline(r.device, r.pipeline, nullptr);
    r.pipeline = VK_NULL_HANDLE;
    if (r.pipelineLayout) vkDestroyPipelineLayout(r.device, r.pipelineLayout, nullptr);
    if (r.textureSetLayout) vkDestroyDescriptorSetLayout(r.device, r.textureSetLayout, nullptr);
    r.textureSetLayout = VK_NULL_HANDLE;
    r.pipelineLayout = VK_NULL_HANDLE;
    if (r.vertexBuffer) vkDestroyBuffer(r.device, r.vertexBuffer, nullptr);
    r.vertexBuffer = VK_NULL_HANDLE;
    if (r.vertexMemory) vkFreeMemory(r.device, r.vertexMemory, nullptr);
    r.vertexMemory = VK_NULL_HANDLE;
    if (r.renderPass) vkDestroyRenderPass(r.device, r.renderPass, nullptr);
    r.renderPass = VK_NULL_HANDLE;
    if (r.commandPool) vkDestroyCommandPool(r.device, r.commandPool, nullptr);
    r.commandPool = VK_NULL_HANDLE;
    r.commands.clear();
    if (r.swapchain) vkDestroySwapchainKHR(r.device, r.swapchain, nullptr);
    r.swapchain = VK_NULL_HANDLE;
    if (r.acquired) vkDestroySemaphore(r.device, r.acquired, nullptr);
    for (auto semaphore : r.rendered) if (semaphore) vkDestroySemaphore(r.device, semaphore, nullptr);
    r.rendered.clear();
    if (r.fence) vkDestroyFence(r.device, r.fence, nullptr);
    r.acquired = VK_NULL_HANDLE;
    r.fence = VK_NULL_HANDLE;
}


struct Vertex { float position[3]; float color[3]; float uvData[3]; };
// Contiguous per-object ranges are the foundation for binding one material/texture per draw.
struct DrawBatch { uint32_t firstVertex=0; uint32_t vertexCount=0; int objectId=-1; bool textured=false; };
float g_yaw = 0.55f, g_pitch = -0.35f, g_zoom = 1.0f;
float g_cameraX=0.0f,g_cameraY=0.0f,g_cameraZ=0.0f;
std::mutex g_cameraMutex;
float g_viewportAspect = 1.0f;
struct ObjectTransform {
    float x=0.0f,y=0.0f,z=0.0f;
    float rotationX=0.0f,rotationY=0.0f,rotationZ=0.0f;
    float scale=1.0f;
};
struct MeshCorner { std::array<float, 3> position{}; std::array<float, 3> normal{}; std::array<float, 2> uv{}; };
using MeshTriangle = std::array<MeshCorner, 3>;
struct SceneObject {
    int id;
    ObjectTransform transform;
    int meshType=0;
    std::vector<MeshTriangle> customMesh;
    bool customHasUvs=false;
    int textureWidth=0;
    int textureHeight=0;
    std::shared_ptr<const std::vector<uint8_t>> textureRgba;
    std::array<float,3> emissionColor{0.0f,0.0f,0.0f};
    float emissionStrength=0.0f;
};
std::mutex g_sceneMutex;
std::vector<SceneObject> g_sceneObjects = {
    {1, {0.0f,-0.58f,0.0f,0.0f,0.0f,0.0f,20.0f}, 3},
    {2, {3.2f,3.0f,-3.5f,0.0f,0.0f,0.0f,0.42f}, 1},
    {101, {-1.65f,0.0f,0.0f,0.0f,0.25f,0.0f,0.48f}},
    {102, {0.0f,0.0f,0.0f,0.0f,0.0f,0.0f,0.56f}},
    {103, {1.65f,0.0f,0.0f,0.0f,5.78f,0.0f,0.48f}}
};
int g_selectedObjectId = 102;
std::vector<int> g_selectedObjectIds = {102};
int g_contactObjectId = -1;
// One local lamp light for the room demo. Access is protected by g_sceneMutex.
bool g_pointLightEnabled = false;
float g_pointLightX=0.0f,g_pointLightY=0.0f,g_pointLightZ=0.0f;
std::array<float,3> g_pointLightColor{1.0f,0.78f,0.48f};
float g_pointLightIntensity=0.0f;
// Stylized water is an environment feature like the point lamp, not a pickable scene object.
// Access is protected by g_sceneMutex.
bool g_waterEnabled = false;
float g_waterLevel = -0.35f;
float g_waterSea = 1.0f / 3.0f;
float g_waterTsunami = 0.0f;
float g_waterCenter = -160.0f;
bool g_cameraOrtho = false;
std::chrono::steady_clock::time_point g_waterEpoch = std::chrono::steady_clock::now();
struct WaterUniforms {
    float viewProj[16];
    float camPos[4];
    float sunDir[4];
    float time;
    float level;
    float gridOrigin[2];
    float seaState;
    float tsunami;
    float tsunamiCenter;
    float pad1; // std140 rounds the block size up to a vec4 boundary
    float raftInfluence[4];
};
static_assert(sizeof(WaterUniforms) == 144, "WaterUniforms must match the std140 WaterUBO layout");

struct SplashParticle {
    float x, y, z, vx, vy, vz, life, maxLife, size;
};
std::mutex g_particleMutex;
std::vector<SplashParticle> g_particles;
float g_raftInfluence[4] = {0.0f, 0.0f, 1.0f, 0.0f};

float painterlyChannel(float c) {
    static const std::array<float, 256> table = [] {
        std::array<float, 256> t{};
        for (int i = 0; i < 256; ++i) {
            const float b = std::floor((static_cast<float>(i) / 255.0f) * 22.0f) / 22.0f + 0.5f / 22.0f;
            t[static_cast<size_t>(i)] = std::pow(std::clamp(b, 0.0f, 1.0f), 1.0f / 1.9f);
        }
        return t;
    }();
    const int idx = std::clamp(static_cast<int>(c * 255.0f), 0, 255);
    return table[static_cast<size_t>(idx)];
}

struct CachedObjectTransform {
    float cx, sx, cy, sy, cz, sz, scale;
    float x, y, z;
};
CachedObjectTransform cacheObjectTransform(const ObjectTransform& t) {
    return {std::cos(t.rotationX), std::sin(t.rotationX),
            std::cos(t.rotationY), std::sin(t.rotationY),
            std::cos(t.rotationZ), std::sin(t.rotationZ),
            t.scale, t.x, t.y, t.z};
}
void transformObjectPointCached(const float point[3], const CachedObjectTransform& t,
                                float& x, float& y, float& z) {
    const float px=point[0]*t.scale, py=point[1]*t.scale, pz=point[2]*t.scale;
    const float y1=py*t.cx-pz*t.sx, z1=py*t.sx+pz*t.cx;
    const float x2=px*t.cy+z1*t.sy, z2=-px*t.sy+z1*t.cy;
    x=x2*t.cz-y1*t.sz+t.x; y=x2*t.sz+y1*t.cz+t.y; z=z2+t.z;
}
void transformObjectDirectionCached(const float direction[3], const CachedObjectTransform& t,
                                    float& x, float& y, float& z) {
    const float y1=direction[1]*t.cx-direction[2]*t.sx;
    const float z1=direction[1]*t.sx+direction[2]*t.cx;
    const float x2=direction[0]*t.cy+z1*t.sy, z2=-direction[0]*t.sy+z1*t.cy;
    x=x2*t.cz-y1*t.sz; y=x2*t.sz+y1*t.cz; z=z2;
    const float length=std::sqrt(x*x+y*y+z*z);
    if(length>1e-8f){x/=length;y/=length;z/=length;}
}

void transformObjectDirection(const float direction[3], const ObjectTransform& transform,
                              float& x, float& y, float& z) {
    const float cx=std::cos(transform.rotationX),sx=std::sin(transform.rotationX);
    const float cy=std::cos(transform.rotationY),sy=std::sin(transform.rotationY);
    const float cz=std::cos(transform.rotationZ),sz=std::sin(transform.rotationZ);
    const float y1=direction[1]*cx-direction[2]*sx,z1=direction[1]*sx+direction[2]*cx;
    const float x2=direction[0]*cy+z1*sy,z2=-direction[0]*sy+z1*cy;
    x=x2*cz-y1*sz; y=x2*sz+y1*cz; z=z2;
    const float length=std::sqrt(x*x+y*y+z*z);
    if(length>1e-8f){x/=length;y/=length;z/=length;}
}
void transformObjectPoint(const float point[3], const ObjectTransform& transform,
                          float& x, float& y, float& z) {
    float px=point[0]*transform.scale,py=point[1]*transform.scale,pz=point[2]*transform.scale;
    const float cx=std::cos(transform.rotationX),sx=std::sin(transform.rotationX),cy=std::cos(transform.rotationY),sy=std::sin(transform.rotationY),cz=std::cos(transform.rotationZ),sz=std::sin(transform.rotationZ);
    const float y1=py*cx-pz*sx,z1=py*sx+pz*cx;
    const float x2=px*cy+z1*sy,z2=-px*sy+z1*cy;
    x=x2*cz-y1*sz+transform.x;y=x2*sz+y1*cz+transform.y;z=z2+transform.z;
}
std::vector<MeshTriangle> buildPrimitiveMesh(int meshType) {
    std::vector<MeshTriangle> triangles;
    auto addUv=[&](std::array<float,3> a,std::array<float,3> b,std::array<float,3> c,
                   std::array<float,2> uva,std::array<float,2> uvb,std::array<float,2> uvc){
        const std::array<float,3> ab{b[0]-a[0],b[1]-a[1],b[2]-a[2]};
        const std::array<float,3> ac{c[0]-a[0],c[1]-a[1],c[2]-a[2]};
        std::array<float,3> n{ab[1]*ac[2]-ab[2]*ac[1],ab[2]*ac[0]-ab[0]*ac[2],ab[0]*ac[1]-ab[1]*ac[0]};
        const float length=std::sqrt(n[0]*n[0]+n[1]*n[1]+n[2]*n[2]);
        if(length>1e-8f) for(float& component:n) component/=length;
        triangles.push_back({MeshCorner{a,n,uva},MeshCorner{b,n,uvb},MeshCorner{c,n,uvc}});
    };
    if(meshType==1) {
        constexpr int rings=12,segments=20; constexpr float pi=3.14159265358979323846f;
        for(int r=0;r<rings;++r) for(int segment=0;segment<segments;++segment) {
            const float p0=-pi*0.5f+pi*static_cast<float>(r)/rings,p1=-pi*0.5f+pi*static_cast<float>(r+1)/rings;
            const float t0=2*pi*static_cast<float>(segment)/segments,t1=2*pi*static_cast<float>(segment+1)/segments;
            const float u0=static_cast<float>(segment)/segments,u1=static_cast<float>(segment+1)/segments;
            const float v0=static_cast<float>(r)/rings,v1=static_cast<float>(r+1)/rings;
            auto point=[](float p,float t){return std::array<float,3>{std::cos(p)*std::cos(t),std::sin(p),std::cos(p)*std::sin(t)};};
            auto a=point(p0,t0),b=point(p0,t1),c=point(p1,t1),d=point(p1,t0);
            if(r>0) addUv(a,b,d,{u0,v0},{u1,v0},{u0,v1});
            if(r<rings-1) addUv(b,c,d,{u1,v0},{u1,v1},{u0,v1});
        }
    } else if(meshType==2) {
        constexpr int segments=24; constexpr float tau=6.28318530717958647692f;
        for(int i=0;i<segments;++i) {
            const float a=tau*static_cast<float>(i)/segments,b=tau*static_cast<float>(i+1)/segments;
            const float u0=static_cast<float>(i)/segments,u1=static_cast<float>(i+1)/segments;
            std::array<float,3> ba{std::cos(a),-1,std::sin(a)},bb{std::cos(b),-1,std::sin(b)};
            std::array<float,3> ta{std::cos(a),1,std::sin(a)},tb{std::cos(b),1,std::sin(b)};
            addUv(ba,bb,tb,{u0,0},{u1,0},{u1,1});
            addUv(ba,tb,ta,{u0,0},{u1,1},{u0,1});
            const std::array<float,2> center{0.5f,0.5f};
            const std::array<float,2> uvBa{0.5f+0.5f*std::cos(a),0.5f+0.5f*std::sin(a)};
            const std::array<float,2> uvBb{0.5f+0.5f*std::cos(b),0.5f+0.5f*std::sin(b)};
            addUv({0,-1,0},bb,ba,center,uvBb,uvBa);
            addUv({0,1,0},ta,tb,center,uvBa,uvBb);
        }
    } else if(meshType==3) {
        addUv({-10,0,-10},{10,0,10},{10,0,-10},{0,0},{1,1},{1,0});
        addUv({-10,0,-10},{-10,0,10},{10,0,10},{0,0},{0,1},{1,1});
    } else {
        const float f[6][4][3]={
          {{-1,-1,1},{1,-1,1},{1,1,1},{-1,1,1}},{{1,-1,-1},{-1,-1,-1},{-1,1,-1},{1,1,-1}},
          {{1,-1,1},{1,-1,-1},{1,1,-1},{1,1,1}},{{-1,-1,-1},{-1,-1,1},{-1,1,1},{-1,1,-1}},
          {{-1,1,1},{1,1,1},{1,1,-1},{-1,1,-1}},{{-1,-1,-1},{1,-1,-1},{1,-1,1},{-1,-1,1}}};
        const std::array<float,2> uv0{0,0},uv1{1,0},uv2{1,1},uv3{0,1};
        for(const auto& q:f){
            std::array<float,3> a{q[0][0],q[0][1],q[0][2]},b{q[1][0],q[1][1],q[1][2]};
            std::array<float,3> c{q[2][0],q[2][1],q[2][2]},d{q[3][0],q[3][1],q[3][2]};
            addUv(a,b,c,uv0,uv1,uv2);addUv(a,c,d,uv0,uv2,uv3);
        }
    }
    return triangles;
}
std::vector<Vertex> cubeVertices(float viewportAspect, std::vector<DrawBatch>* drawBatches = nullptr) {
    const float faceColors[6][3]={{0.96f,0.96f,0.96f},{0.58f,0.58f,0.58f},{0.82f,0.82f,0.82f},{0.48f,0.48f,0.48f},{0.90f,0.90f,0.90f},{0.34f,0.34f,0.34f}};
    struct CameraVertex{float x,y,depth;std::array<float,2> uv{};float hasUv=0.0f;std::array<float,3> normal{0.0f,1.0f,0.0f};float localLamp=0.0f;};
    float yaw,pitch,zoom,cameraX,cameraY,cameraZ;bool ortho;
    {std::lock_guard<std::mutex> lock(g_cameraMutex);yaw=g_yaw;pitch=g_pitch;zoom=g_zoom;ortho=g_cameraOrtho;cameraX=g_cameraX;cameraY=g_cameraY;cameraZ=g_cameraZ;}
    // Keep scene objects in place while building this frame. Copying SceneObject here
    // deep-copied every custom triangle mesh on every frame, causing avoidable CPU spikes.
    std::lock_guard<std::mutex> sceneLock(g_sceneMutex);
    const auto& objects = g_sceneObjects;
    const int selectedId = g_selectedObjectId;
    const std::vector<int> selectedIds = g_selectedObjectIds;
    const int contactId = g_contactObjectId;
    std::vector<Vertex> out;out.reserve(objects.size()*144);
    static const std::array<std::vector<MeshTriangle>,4> primitiveMeshes = [] {
        std::array<std::vector<MeshTriangle>,4> meshes;
        for (int type=0; type<4; ++type) meshes[static_cast<size_t>(type)] = buildPrimitiveMesh(type);
        return meshes;
    }();
    const float cy=std::cos(yaw),sy=std::sin(yaw),cp=std::cos(pitch),sp=std::sin(pitch);
    constexpr float nearPlane=0.12f,farPlane=500.0f;
    // Reused scratch buffers: per-triangle heap allocation was the dominant CPU cost.
    thread_local std::vector<CameraVertex> polygon, clipNear, clipFar;
    polygon.reserve(8); clipNear.reserve(8); clipFar.reserve(8);
    auto clipPlane=[](const std::vector<CameraVertex>& input,float plane,bool greater,std::vector<CameraVertex>& result){
        result.clear();if(input.empty())return;
        CameraVertex previous=input.back();bool prev=greater?previous.depth>=plane:previous.depth<=plane;
        for(const auto& current:input){bool inside=greater?current.depth>=plane:current.depth<=plane;
            if(inside!=prev){float den=current.depth-previous.depth;if(std::fabs(den)>1e-7f){float t=(plane-previous.depth)/den;result.push_back({previous.x+(current.x-previous.x)*t,previous.y+(current.y-previous.y)*t,plane,{previous.uv[0]+(current.uv[0]-previous.uv[0])*t,previous.uv[1]+(current.uv[1]-previous.uv[1])*t},previous.hasUv+(current.hasUv-previous.hasUv)*t,{previous.normal[0]+(current.normal[0]-previous.normal[0])*t,previous.normal[1]+(current.normal[1]-previous.normal[1])*t,previous.normal[2]+(current.normal[2]-previous.normal[2])*t},previous.localLamp+(current.localLamp-previous.localLamp)*t});}}
            if(inside)result.push_back(current);previous=current;prev=inside;
        }
    };
    for(const auto& object:objects){
        const uint32_t objectFirstVertex = static_cast<uint32_t>(out.size());
        const auto& mesh = object.customMesh.empty()
            ? primitiveMeshes[static_cast<size_t>(std::clamp(object.meshType, 0, 3))]
            : object.customMesh;
        const CachedObjectTransform objectTransform = cacheObjectTransform(object.transform);
        for(size_t ti=0;ti<mesh.size();++ti){
            polygon.clear();
            for(const auto& vertex:mesh[ti]){
                float x,y,z;transformObjectPointCached(vertex.position.data(),objectTransform,x,y,z);
                const float worldX=x,worldY=y,worldZ=z;
                x-=cameraX;y-=cameraY;z-=cameraZ;
                const float rx=x*cy-z*sy,rz=x*sy+z*cy,ry=y*cp-rz*sp,rz2=y*sp+rz*cp;
                const bool hasTexture = object.textureWidth > 0 && object.textureHeight > 0 &&
                    object.textureRgba && object.textureRgba->size() ==
                        static_cast<size_t>(object.textureWidth) * static_cast<size_t>(object.textureHeight) * 4u &&
                    object.customHasUvs;
                float nx,ny,nz;transformObjectDirectionCached(vertex.normal.data(),objectTransform,nx,ny,nz);
                const float cnx=nx*cy-nz*sy,cnz=nx*sy+nz*cy,cny=ny*cp-cnz*sp,cnz2=ny*sp+cnz*cp;
                float lampContribution=0.0f;
                if(g_pointLightEnabled && g_pointLightIntensity>0.0f) {
                    const float lx=g_pointLightX-worldX,ly=g_pointLightY-worldY,lz=g_pointLightZ-worldZ;
                    const float distance=std::sqrt(lx*lx+ly*ly+lz*lz);
                    if(distance>1e-4f && distance<4.5f) {
                        const float lambert=std::max(0.0f,(nx*lx+ny*ly+nz*lz)/distance);
                        const float attenuation=1.0f-distance/4.5f;
                        lampContribution=g_pointLightIntensity*lambert*attenuation*attenuation;
                    }
                }
                polygon.push_back({rx,ry,-rz2,vertex.uv,hasTexture?2.0f:(object.customHasUvs?1.0f:0.0f),{cnx,cny,cnz2},lampContribution});
            }
            clipPlane(polygon,nearPlane,true,clipNear);clipPlane(clipNear,farPlane,false,clipFar);if(clipFar.size()<3)continue;
            const bool contact=object.id==contactId;
            const bool selected=object.id==selectedId || std::find(selectedIds.begin(),selectedIds.end(),object.id)!=selectedIds.end();
            const float boost=selected?1.04f:0.90f;
            const float groundColor[3]={0.20f,0.48f,0.25f};
            const float sunColor[3]={1.0f,0.78f,0.20f};
            const float customColor[3]={0.78f,0.78f,0.78f};
            const float contactColor[3]={0.16f,0.78f,0.27f};
            const float orthoHalfH=5.0f/zoom;
            for(size_t tri=1;tri+1<clipFar.size();++tri){const CameraVertex pts[3]={clipFar[0],clipFar[tri],clipFar[tri+1]};
                for(const auto& point:pts){Vertex v{};
                    if(ortho){v.position[0]=point.x/(orthoHalfH*viewportAspect);v.position[1]=-point.y/orthoHalfH;
                        v.position[2]=(point.depth-nearPlane)/(farPlane-nearPlane);}
                    else{v.position[0]=point.x*1.55f/(point.depth*viewportAspect);v.position[1]=-point.y*1.55f/point.depth;
                        v.position[2]=farPlane/(farPlane-nearPlane)-(farPlane*nearPlane)/((farPlane-nearPlane)*point.depth);}
                    v.uvData[0]=point.uv[0];v.uvData[1]=point.uv[1];v.uvData[2]=point.hasUv;
                    const float diffuse=std::max(0.0f,point.normal[0]*0.35f+point.normal[1]*0.82f+point.normal[2]*0.45f);
                    const float customLighting=0.32f+0.68f*diffuse;
                    const float localLamp=point.localLamp;
                    for(int ch=0;ch<3;++ch){
                        const float base=object.meshType==3?groundColor[ch]:(object.id==2?sunColor[ch]:(contact?contactColor[ch]:(object.customMesh.empty()?(object.meshType==0?faceColors[static_cast<int>(std::min<size_t>(ti/2,5))][ch]:faceColors[2][ch]):customColor[ch])));
                        const float selectionBoost=contact?1.0f:boost;
                        const float diffuseWithLamp=customLighting+localLamp*g_pointLightColor[static_cast<size_t>(ch)];
                        v.color[ch]=base*selectionBoost*(object.customMesh.empty()?1.0f:diffuseWithLamp)
                            + object.emissionColor[static_cast<size_t>(ch)]*object.emissionStrength;
                    }
                    // Painterly pass matching the water shader: horizon fog, banding, gamma.
                    const float fog=1.0f-std::exp(-point.depth*0.022f);
                    constexpr float fogHorizon[3]={0.62f,0.74f,0.74f};
                    for(int ch=0;ch<3;++ch){
                        const float c=v.color[ch]*(1.0f-fog)+fogHorizon[ch]*fog;
                        v.color[ch]=painterlyChannel(c);
                    }
                    out.push_back(v);
                }
            }
        }
        const uint32_t objectVertexCount = static_cast<uint32_t>(out.size()) - objectFirstVertex;
        if (drawBatches != nullptr && objectVertexCount > 0) {
            const bool textured = object.textureWidth > 0 && object.textureHeight > 0 &&
                object.textureRgba && object.textureRgba->size() ==
                    static_cast<size_t>(object.textureWidth) * static_cast<size_t>(object.textureHeight) * 4u &&
                object.customHasUvs;
            drawBatches->push_back({objectFirstVertex, objectVertexCount, object.id, textured});
        }
    }
    return out;
}
bool createTriangleResources(Renderer& r) {
    const float viewportAspect = static_cast<float>(r.extent.width) / static_cast<float>(std::max(1u, r.extent.height));
    { std::lock_guard<std::mutex> lock(g_cameraMutex); g_viewportAspect = viewportAspect; }
    const auto vertices = cubeVertices(viewportAspect);
    VkBufferCreateInfo bufferInfo{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bufferInfo.size = sizeof(Vertex) * (256u * 2048u);
    bufferInfo.usage = VK_BUFFER_USAGE_VERTEX_BUFFER_BIT;
    bufferInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    if (!ok(vkCreateBuffer(r.device, &bufferInfo, nullptr, &r.vertexBuffer))) return false;
    VkMemoryRequirements requirements{};
    vkGetBufferMemoryRequirements(r.device, r.vertexBuffer, &requirements);
    VkPhysicalDeviceMemoryProperties memoryProperties{};
    vkGetPhysicalDeviceMemoryProperties(r.physical, &memoryProperties);
    uint32_t memoryType = UINT32_MAX;
    for (uint32_t i = 0; i < memoryProperties.memoryTypeCount; ++i) {
        const auto flags = memoryProperties.memoryTypes[i].propertyFlags;
        if ((requirements.memoryTypeBits & (1u << i)) &&
            (flags & (VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) ==
                (VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
            memoryType = i; break;
        }
    }
    if (memoryType == UINT32_MAX) return false;
    VkMemoryAllocateInfo allocation{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    allocation.allocationSize = requirements.size;
    allocation.memoryTypeIndex = memoryType;
    if (!ok(vkAllocateMemory(r.device, &allocation, nullptr, &r.vertexMemory))) return false;
    if (!ok(vkBindBufferMemory(r.device, r.vertexBuffer, r.vertexMemory, 0))) return false;
    void* mapped = nullptr;
    if (!ok(vkMapMemory(r.device, r.vertexMemory, 0, sizeof(Vertex) * vertices.size(), 0, &mapped))) return false;
    std::copy(vertices.begin(), vertices.end(), static_cast<Vertex*>(mapped));
    vkUnmapMemory(r.device, r.vertexMemory);

    VkShaderModuleCreateInfo vertexInfo{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    vertexInfo.codeSize = sizeof(ella::shaders::kVertex);
    vertexInfo.pCode = ella::shaders::kVertex;
    VkShaderModule vertexShader = VK_NULL_HANDLE;
    VkResult vertexModuleResult = vkCreateShaderModule(r.device, &vertexInfo, nullptr, &vertexShader);
    if (!ok(vertexModuleResult)) {
        __android_log_print(ANDROID_LOG_ERROR, "EllaVulkan", "Vertex shader module creation failed: %d", vertexModuleResult);
        return false;
    }
    VkShaderModuleCreateInfo fragmentInfo{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    fragmentInfo.codeSize = sizeof(ella::shaders::kFragment);
    fragmentInfo.pCode = ella::shaders::kFragment;
    VkShaderModule fragmentShader = VK_NULL_HANDLE;
    VkResult fragmentModuleResult = vkCreateShaderModule(r.device, &fragmentInfo, nullptr, &fragmentShader);
    if (!ok(fragmentModuleResult)) {
        __android_log_print(ANDROID_LOG_ERROR, "EllaVulkan", "Fragment shader module creation failed: %d", fragmentModuleResult);
        vkDestroyShaderModule(r.device, vertexShader, nullptr);
        return false;
    }

    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
    stages[0].module = vertexShader;
    stages[0].pName = "main";
    stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
    stages[1].module = fragmentShader;
    stages[1].pName = "main";

    VkVertexInputBindingDescription binding{0, sizeof(Vertex), VK_VERTEX_INPUT_RATE_VERTEX};
    VkVertexInputAttributeDescription attributes[3] = {{0,0,VK_FORMAT_R32G32B32_SFLOAT,0},{1,0,VK_FORMAT_R32G32B32_SFLOAT,static_cast<uint32_t>(offsetof(Vertex,color))},{2,0,VK_FORMAT_R32G32B32_SFLOAT,static_cast<uint32_t>(offsetof(Vertex,uvData))}};
    VkPipelineVertexInputStateCreateInfo vertexInput{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    vertexInput.vertexBindingDescriptionCount = 1;
    vertexInput.pVertexBindingDescriptions = &binding;
    vertexInput.vertexAttributeDescriptionCount = 3;
    vertexInput.pVertexAttributeDescriptions = attributes;
    VkPipelineInputAssemblyStateCreateInfo assembly{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
    assembly.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    VkViewport viewport{0.0f, 0.0f, static_cast<float>(r.extent.width), static_cast<float>(r.extent.height), 0.0f, 1.0f};
    VkRect2D scissor{{0, 0}, r.extent};
    VkPipelineViewportStateCreateInfo viewportState{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    viewportState.viewportCount = 1; viewportState.pViewports = &viewport;
    viewportState.scissorCount = 1; viewportState.pScissors = &scissor;
    VkPipelineRasterizationStateCreateInfo raster{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
    raster.polygonMode = VK_POLYGON_MODE_FILL;
    raster.cullMode = VK_CULL_MODE_NONE;
    raster.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
    raster.lineWidth = 1.0f;
    VkPipelineMultisampleStateCreateInfo multisample{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
    multisample.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
    VkPipelineDepthStencilStateCreateInfo depthState{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO};
    depthState.depthTestEnable=VK_TRUE; depthState.depthWriteEnable=VK_TRUE; depthState.depthCompareOp=VK_COMPARE_OP_LESS;
    depthState.minDepthBounds=0.0f; depthState.maxDepthBounds=1.0f;
    VkPipelineColorBlendAttachmentState blendAttachment{};
    blendAttachment.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT |
        VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
    VkPipelineColorBlendStateCreateInfo blend{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    blend.attachmentCount = 1; blend.pAttachments = &blendAttachment;
    VkDescriptorSetLayoutBinding textureBinding{};
    textureBinding.binding = 0;
    textureBinding.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    textureBinding.descriptorCount = 1;
    textureBinding.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;
    VkDescriptorSetLayoutCreateInfo textureLayoutInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
    textureLayoutInfo.bindingCount = 1;
    textureLayoutInfo.pBindings = &textureBinding;
    if (!ok(vkCreateDescriptorSetLayout(r.device, &textureLayoutInfo, nullptr, &r.textureSetLayout))) return false;
    VkPipelineLayoutCreateInfo layoutInfo{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    layoutInfo.setLayoutCount = 1;
    layoutInfo.pSetLayouts = &r.textureSetLayout;
    const bool layoutOk = ok(vkCreatePipelineLayout(r.device, &layoutInfo, nullptr, &r.pipelineLayout));
    VkGraphicsPipelineCreateInfo pipelineInfo{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    pipelineInfo.stageCount = 2; pipelineInfo.pStages = stages;
    pipelineInfo.pVertexInputState = &vertexInput;
    pipelineInfo.pInputAssemblyState = &assembly;
    pipelineInfo.pViewportState = &viewportState;
    pipelineInfo.pRasterizationState = &raster;
    pipelineInfo.pMultisampleState = &multisample;
    pipelineInfo.pDepthStencilState = &depthState;
    pipelineInfo.pColorBlendState = &blend;
    pipelineInfo.layout = r.pipelineLayout;
    pipelineInfo.renderPass = r.renderPass;
    pipelineInfo.subpass = 0;
    VkResult pipelineResult = layoutOk
        ? vkCreateGraphicsPipelines(r.device, VK_NULL_HANDLE, 1, &pipelineInfo, nullptr, &r.pipeline)
        : VK_ERROR_INITIALIZATION_FAILED;
    const bool pipelineOk = layoutOk && ok(pipelineResult);
    if (!pipelineOk) {
        __android_log_print(ANDROID_LOG_ERROR, "EllaVulkan", "Graphics pipeline creation failed: %d", pipelineResult);
    }
    vkDestroyShaderModule(r.device, vertexShader, nullptr);
    vkDestroyShaderModule(r.device, fragmentShader, nullptr);
    return pipelineOk;
}
bool createWaterHostBuffer(Renderer& r, VkDeviceSize size, VkBufferUsageFlags usage,
                           const void* data, VkBuffer& buffer, VkDeviceMemory& memory) {
    VkBufferCreateInfo bufferInfo{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bufferInfo.size = size;
    bufferInfo.usage = usage;
    bufferInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    if (!ok(vkCreateBuffer(r.device, &bufferInfo, nullptr, &buffer))) return false;
    VkMemoryRequirements requirements{};
    vkGetBufferMemoryRequirements(r.device, buffer, &requirements);
    VkPhysicalDeviceMemoryProperties memoryProperties{};
    vkGetPhysicalDeviceMemoryProperties(r.physical, &memoryProperties);
    uint32_t memoryType = UINT32_MAX;
    for (uint32_t i = 0; i < memoryProperties.memoryTypeCount; ++i) {
        const auto flags = memoryProperties.memoryTypes[i].propertyFlags;
        if ((requirements.memoryTypeBits & (1u << i)) &&
            (flags & (VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) ==
                (VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
            memoryType = i; break;
        }
    }
    if (memoryType == UINT32_MAX) {
        vkDestroyBuffer(r.device, buffer, nullptr); buffer = VK_NULL_HANDLE; return false;
    }
    VkMemoryAllocateInfo allocation{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    allocation.allocationSize = requirements.size;
    allocation.memoryTypeIndex = memoryType;
    if (!ok(vkAllocateMemory(r.device, &allocation, nullptr, &memory))) {
        vkDestroyBuffer(r.device, buffer, nullptr); buffer = VK_NULL_HANDLE; return false;
    }
    if (!ok(vkBindBufferMemory(r.device, buffer, memory, 0))) {
        vkFreeMemory(r.device, memory, nullptr); memory = VK_NULL_HANDLE;
        vkDestroyBuffer(r.device, buffer, nullptr); buffer = VK_NULL_HANDLE; return false;
    }
    if (data != nullptr) {
        void* mapped = nullptr;
        if (!ok(vkMapMemory(r.device, memory, 0, size, 0, &mapped))) {
            vkFreeMemory(r.device, memory, nullptr); memory = VK_NULL_HANDLE;
            vkDestroyBuffer(r.device, buffer, nullptr); buffer = VK_NULL_HANDLE; return false;
        }
        std::memcpy(mapped, data, static_cast<size_t>(size));
        vkUnmapMemory(r.device, memory);
    }
    return true;
}

// Exponentially spaced camera-centred grid: dense near the camera for short swells,
// sparse towards the fogged horizon so the whole surface stays cheap on mobile GPUs.
constexpr int kWaterGridCells = 256;
constexpr float kWaterGridExtent = 200.0f;
constexpr float kWaterGridFalloff = 5.0f;
float waterGridCoordinate(int index) {
    const float half = static_cast<float>(kWaterGridCells) * 0.5f;
    const float u = (static_cast<float>(index) - half) / half;
    const float magnitude = (std::exp(kWaterGridFalloff * std::fabs(u)) - 1.0f) /
                            (std::exp(kWaterGridFalloff) - 1.0f);
    return (u < 0.0f ? -magnitude : magnitude) * kWaterGridExtent;
}

bool createWaterResources(Renderer& r) {
    constexpr int side = kWaterGridCells + 1;
    std::vector<float> vertices(static_cast<size_t>(side) * side * 3u);
    for (int z = 0; z < side; ++z) {
        const float pz = waterGridCoordinate(z);
        for (int x = 0; x < side; ++x) {
            const size_t base = (static_cast<size_t>(z) * side + static_cast<size_t>(x)) * 3u;
            vertices[base] = waterGridCoordinate(x);
            vertices[base + 1] = 0.0f;
            vertices[base + 2] = pz;
        }
    }
    std::vector<uint32_t> indices(static_cast<size_t>(kWaterGridCells) * kWaterGridCells * 6u);
    size_t cursor = 0;
    for (int z = 0; z < kWaterGridCells; ++z) {
        for (int x = 0; x < kWaterGridCells; ++x) {
            const uint32_t a = static_cast<uint32_t>(z * side + x);
            const uint32_t b = a + 1u;
            const uint32_t c = a + static_cast<uint32_t>(side);
            const uint32_t d = c + 1u;
            indices[cursor++] = a; indices[cursor++] = c; indices[cursor++] = b;
            indices[cursor++] = b; indices[cursor++] = c; indices[cursor++] = d;
        }
    }
    r.waterIndexCount = static_cast<uint32_t>(indices.size());
    if (!createWaterHostBuffer(r, sizeof(float) * vertices.size(), VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                               vertices.data(), r.waterVertexBuffer, r.waterVertexMemory) ||
        !createWaterHostBuffer(r, sizeof(uint32_t) * indices.size(), VK_BUFFER_USAGE_INDEX_BUFFER_BIT,
                               indices.data(), r.waterIndexBuffer, r.waterIndexMemory) ||
        !createWaterHostBuffer(r, sizeof(WaterUniforms), VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT,
                               nullptr, r.waterUniformBuffer, r.waterUniformMemory)) {
        destroyWaterResources(r);
        return false;
    }
    VkDescriptorSetLayoutBinding uniformBinding{};
    uniformBinding.binding = 0;
    uniformBinding.descriptorType = VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
    uniformBinding.descriptorCount = 1;
    uniformBinding.stageFlags = VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;
    VkDescriptorSetLayoutCreateInfo setLayoutInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
    setLayoutInfo.bindingCount = 1;
    setLayoutInfo.pBindings = &uniformBinding;
    if (!ok(vkCreateDescriptorSetLayout(r.device, &setLayoutInfo, nullptr, &r.waterSetLayout))) {
        destroyWaterResources(r); return false;
    }
    VkDescriptorPoolSize poolSize{VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 1};
    VkDescriptorPoolCreateInfo poolInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    poolInfo.maxSets = 1;
    poolInfo.poolSizeCount = 1;
    poolInfo.pPoolSizes = &poolSize;
    if (!ok(vkCreateDescriptorPool(r.device, &poolInfo, nullptr, &r.waterDescriptorPool))) {
        destroyWaterResources(r); return false;
    }
    VkDescriptorSetAllocateInfo setAlloc{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
    setAlloc.descriptorPool = r.waterDescriptorPool;
    setAlloc.descriptorSetCount = 1;
    setAlloc.pSetLayouts = &r.waterSetLayout;
    if (!ok(vkAllocateDescriptorSets(r.device, &setAlloc, &r.waterDescriptorSet))) {
        destroyWaterResources(r); return false;
    }
    VkDescriptorBufferInfo bufferDescriptor{};
    bufferDescriptor.buffer = r.waterUniformBuffer;
    bufferDescriptor.offset = 0;
    bufferDescriptor.range = sizeof(WaterUniforms);
    VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
    write.dstSet = r.waterDescriptorSet;
    write.dstBinding = 0;
    write.descriptorCount = 1;
    write.descriptorType = VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
    write.pBufferInfo = &bufferDescriptor;
    vkUpdateDescriptorSets(r.device, 1, &write, 0, nullptr);

    VkShaderModuleCreateInfo vertexInfo{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    vertexInfo.codeSize = sizeof(ella::shaders::kWaterVertex);
    vertexInfo.pCode = ella::shaders::kWaterVertex;
    VkShaderModule vertexShader = VK_NULL_HANDLE;
    if (!ok(vkCreateShaderModule(r.device, &vertexInfo, nullptr, &vertexShader))) {
        destroyWaterResources(r); return false;
    }
    VkShaderModuleCreateInfo fragmentInfo{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    fragmentInfo.codeSize = sizeof(ella::shaders::kWaterFragment);
    fragmentInfo.pCode = ella::shaders::kWaterFragment;
    VkShaderModule fragmentShader = VK_NULL_HANDLE;
    if (!ok(vkCreateShaderModule(r.device, &fragmentInfo, nullptr, &fragmentShader))) {
        vkDestroyShaderModule(r.device, vertexShader, nullptr);
        destroyWaterResources(r); return false;
    }
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
    stages[0].module = vertexShader;
    stages[0].pName = "main";
    stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
    stages[1].module = fragmentShader;
    stages[1].pName = "main";
    VkVertexInputBindingDescription binding{0, 3u * sizeof(float), VK_VERTEX_INPUT_RATE_VERTEX};
    VkVertexInputAttributeDescription attribute{0, 0, VK_FORMAT_R32G32B32_SFLOAT, 0};
    VkPipelineVertexInputStateCreateInfo vertexInput{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    vertexInput.vertexBindingDescriptionCount = 1;
    vertexInput.pVertexBindingDescriptions = &binding;
    vertexInput.vertexAttributeDescriptionCount = 1;
    vertexInput.pVertexAttributeDescriptions = &attribute;
    VkPipelineInputAssemblyStateCreateInfo assembly{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
    assembly.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    VkViewport viewport{0.0f, 0.0f, static_cast<float>(r.extent.width), static_cast<float>(r.extent.height), 0.0f, 1.0f};
    VkRect2D scissor{{0, 0}, r.extent};
    VkPipelineViewportStateCreateInfo viewportState{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    viewportState.viewportCount = 1; viewportState.pViewports = &viewport;
    viewportState.scissorCount = 1; viewportState.pScissors = &scissor;
    VkPipelineRasterizationStateCreateInfo raster{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
    raster.polygonMode = VK_POLYGON_MODE_FILL;
    raster.cullMode = VK_CULL_MODE_NONE;
    raster.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
    raster.lineWidth = 1.0f;
    VkPipelineMultisampleStateCreateInfo multisample{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
    multisample.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
    VkPipelineDepthStencilStateCreateInfo depthState{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO};
    depthState.depthTestEnable = VK_TRUE; depthState.depthWriteEnable = VK_TRUE;
    depthState.depthCompareOp = VK_COMPARE_OP_LESS;
    depthState.minDepthBounds = 0.0f; depthState.maxDepthBounds = 1.0f;
    VkPipelineColorBlendAttachmentState blendAttachment{};
    blendAttachment.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT |
        VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
    VkPipelineColorBlendStateCreateInfo blend{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    blend.attachmentCount = 1; blend.pAttachments = &blendAttachment;
    VkPipelineLayoutCreateInfo layoutInfo{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    layoutInfo.setLayoutCount = 1;
    layoutInfo.pSetLayouts = &r.waterSetLayout;
    const bool layoutOk = ok(vkCreatePipelineLayout(r.device, &layoutInfo, nullptr, &r.waterPipelineLayout));
    VkGraphicsPipelineCreateInfo pipelineInfo{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    pipelineInfo.stageCount = 2; pipelineInfo.pStages = stages;
    pipelineInfo.pVertexInputState = &vertexInput;
    pipelineInfo.pInputAssemblyState = &assembly;
    pipelineInfo.pViewportState = &viewportState;
    pipelineInfo.pRasterizationState = &raster;
    pipelineInfo.pMultisampleState = &multisample;
    pipelineInfo.pDepthStencilState = &depthState;
    pipelineInfo.pColorBlendState = &blend;
    pipelineInfo.layout = r.waterPipelineLayout;
    pipelineInfo.renderPass = r.renderPass;
    pipelineInfo.subpass = 0;
    const VkResult pipelineResult = layoutOk
        ? vkCreateGraphicsPipelines(r.device, VK_NULL_HANDLE, 1, &pipelineInfo, nullptr, &r.waterPipeline)
        : VK_ERROR_INITIALIZATION_FAILED;
    vkDestroyShaderModule(r.device, vertexShader, nullptr);
    vkDestroyShaderModule(r.device, fragmentShader, nullptr);
    if (!layoutOk || !ok(pipelineResult)) {
        __android_log_print(ANDROID_LOG_ERROR, "EllaVulkan", "Water pipeline creation failed: %d", pipelineResult);
        destroyWaterResources(r);
        return false;
    }

    // Soft alpha-blended foam pipeline: no descriptors, depth test on but no depth write.
    VkPipelineLayoutCreateInfo particleLayoutInfo{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    particleLayoutInfo.setLayoutCount = 0;
    if (!ok(vkCreatePipelineLayout(r.device, &particleLayoutInfo, nullptr, &r.particlePipelineLayout))) {
        destroyWaterResources(r); return false;
    }
    VkShaderModuleCreateInfo particleVertInfo{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    particleVertInfo.codeSize = sizeof(ella::shaders::kParticleVertex);
    particleVertInfo.pCode = ella::shaders::kParticleVertex;
    VkShaderModule particleVert = VK_NULL_HANDLE;
    if (!ok(vkCreateShaderModule(r.device, &particleVertInfo, nullptr, &particleVert))) {
        destroyWaterResources(r); return false;
    }
    VkShaderModuleCreateInfo particleFragInfo{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    particleFragInfo.codeSize = sizeof(ella::shaders::kParticleFragment);
    particleFragInfo.pCode = ella::shaders::kParticleFragment;
    VkShaderModule particleFrag = VK_NULL_HANDLE;
    if (!ok(vkCreateShaderModule(r.device, &particleFragInfo, nullptr, &particleFrag))) {
        vkDestroyShaderModule(r.device, particleVert, nullptr);
        destroyWaterResources(r); return false;
    }
    VkPipelineShaderStageCreateInfo particleStages[2]{};
    particleStages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    particleStages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
    particleStages[0].module = particleVert;
    particleStages[0].pName = "main";
    particleStages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    particleStages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
    particleStages[1].module = particleFrag;
    particleStages[1].pName = "main";
    VkVertexInputBindingDescription particleBinding{0, sizeof(Vertex), VK_VERTEX_INPUT_RATE_VERTEX};
    VkVertexInputAttributeDescription particleAttributes[3] = {
        {0, 0, VK_FORMAT_R32G32B32_SFLOAT, 0},
        {1, 0, VK_FORMAT_R32G32B32_SFLOAT, static_cast<uint32_t>(offsetof(Vertex, color))},
        {2, 0, VK_FORMAT_R32G32B32_SFLOAT, static_cast<uint32_t>(offsetof(Vertex, uvData))}};
    VkPipelineVertexInputStateCreateInfo particleVertexInput{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    particleVertexInput.vertexBindingDescriptionCount = 1;
    particleVertexInput.pVertexBindingDescriptions = &particleBinding;
    particleVertexInput.vertexAttributeDescriptionCount = 3;
    particleVertexInput.pVertexAttributeDescriptions = particleAttributes;
    VkPipelineColorBlendAttachmentState particleBlendAttachment{};
    particleBlendAttachment.blendEnable = VK_TRUE;
    particleBlendAttachment.srcColorBlendFactor = VK_BLEND_FACTOR_SRC_ALPHA;
    particleBlendAttachment.dstColorBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
    particleBlendAttachment.colorBlendOp = VK_BLEND_OP_ADD;
    particleBlendAttachment.srcAlphaBlendFactor = VK_BLEND_FACTOR_ONE;
    particleBlendAttachment.dstAlphaBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
    particleBlendAttachment.alphaBlendOp = VK_BLEND_OP_ADD;
    particleBlendAttachment.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT |
        VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
    VkPipelineColorBlendStateCreateInfo particleBlend{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    particleBlend.attachmentCount = 1; particleBlend.pAttachments = &particleBlendAttachment;
    VkPipelineDepthStencilStateCreateInfo particleDepth{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO};
    particleDepth.depthTestEnable = VK_TRUE; particleDepth.depthWriteEnable = VK_FALSE;
    particleDepth.depthCompareOp = VK_COMPARE_OP_LESS;
    particleDepth.minDepthBounds = 0.0f; particleDepth.maxDepthBounds = 1.0f;
    VkGraphicsPipelineCreateInfo particlePipelineInfo{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    particlePipelineInfo.stageCount = 2; particlePipelineInfo.pStages = particleStages;
    particlePipelineInfo.pVertexInputState = &particleVertexInput;
    particlePipelineInfo.pInputAssemblyState = &assembly;
    particlePipelineInfo.pViewportState = &viewportState;
    particlePipelineInfo.pRasterizationState = &raster;
    particlePipelineInfo.pMultisampleState = &multisample;
    particlePipelineInfo.pDepthStencilState = &particleDepth;
    particlePipelineInfo.pColorBlendState = &particleBlend;
    particlePipelineInfo.layout = r.particlePipelineLayout;
    particlePipelineInfo.renderPass = r.renderPass;
    particlePipelineInfo.subpass = 0;
    const VkResult particleResult = vkCreateGraphicsPipelines(r.device, VK_NULL_HANDLE, 1, &particlePipelineInfo, nullptr, &r.particlePipeline);
    vkDestroyShaderModule(r.device, particleVert, nullptr);
    vkDestroyShaderModule(r.device, particleFrag, nullptr);
    if (!ok(particleResult)) {
        __android_log_print(ANDROID_LOG_ERROR, "EllaVulkan", "Particle pipeline creation failed: %d", particleResult);
        destroyWaterResources(r);
        return false;
    }
    return true;
}

bool createGpuTexture(Renderer& r, int objectId, int width, int height,
                      const uint8_t* pixels, const std::vector<uint8_t>* source, GpuTexture& output);
bool syncGpuTextures(Renderer& r);
bool createSwapchain(Renderer& r) {
    setStatus("Создание swapchain...");
    VkSurfaceCapabilitiesKHR caps{};
    if (!ok(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(r.physical, r.surface, &caps))) return false;
    uint32_t formatCount = 0;
    vkGetPhysicalDeviceSurfaceFormatsKHR(r.physical, r.surface, &formatCount, nullptr);
    if (!formatCount) return false;
    std::vector<VkSurfaceFormatKHR> formats(formatCount);
    vkGetPhysicalDeviceSurfaceFormatsKHR(r.physical, r.surface, &formatCount, formats.data());
    VkSurfaceFormatKHR chosen = formats[0];
    for (const auto& f : formats) {
        if (f.format == VK_FORMAT_R8G8B8A8_UNORM || f.format == VK_FORMAT_B8G8R8A8_UNORM) {
            chosen = f; break;
        }
    }
    if (chosen.format == VK_FORMAT_UNDEFINED) chosen.format = VK_FORMAT_B8G8R8A8_UNORM;
    r.format = chosen.format;
    if (!(caps.supportedUsageFlags & VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)) return false;
    if (caps.currentExtent.width != UINT32_MAX) r.extent = caps.currentExtent;
    else {
        const auto w = static_cast<uint32_t>(std::max(1, ANativeWindow_getWidth(r.window)));
        const auto h = static_cast<uint32_t>(std::max(1, ANativeWindow_getHeight(r.window)));
        r.extent.width = std::clamp(w, caps.minImageExtent.width, caps.maxImageExtent.width);
        r.extent.height = std::clamp(h, caps.minImageExtent.height, caps.maxImageExtent.height);
    }
    uint32_t imageCount = std::max(caps.minImageCount + 1, 2u);
    if (caps.maxImageCount) imageCount = std::min(imageCount, caps.maxImageCount);
    VkSwapchainCreateInfoKHR ci{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
    ci.surface = r.surface; ci.minImageCount = imageCount; ci.imageFormat = chosen.format;
    ci.imageColorSpace = chosen.colorSpace; ci.imageExtent = r.extent; ci.imageArrayLayers = 1;
    ci.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT; ci.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ci.preTransform = caps.currentTransform;
    const VkCompositeAlphaFlagBitsKHR alphaModes[] = {
        VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR, VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR,
        VK_COMPOSITE_ALPHA_POST_MULTIPLIED_BIT_KHR, VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR
    };
    bool alphaSelected = false;
    for (auto mode : alphaModes) {
        if (caps.supportedCompositeAlpha & mode) { ci.compositeAlpha = mode; alphaSelected = true; break; }
    }
    if (!alphaSelected) return false;
    ci.presentMode = VK_PRESENT_MODE_FIFO_KHR; ci.clipped = VK_TRUE;
    VkResult swapchainResult = vkCreateSwapchainKHR(r.device, &ci, nullptr, &r.swapchain);
    if (!ok(swapchainResult)) { setStatus("ОШИБКА: vkCreateSwapchainKHR " + std::to_string(swapchainResult)); return false; }

    uint32_t count = 0;
    vkGetSwapchainImagesKHR(r.device, r.swapchain, &count, nullptr);
    std::vector<VkImage> images(count);
    vkGetSwapchainImagesKHR(r.device, r.swapchain, &count, images.data());
    for (auto image : images) {
        VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        vi.image = image; vi.viewType = VK_IMAGE_VIEW_TYPE_2D; vi.format = r.format;
        vi.subresourceRange.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
        vi.subresourceRange.levelCount = 1; vi.subresourceRange.layerCount = 1;
        VkImageView view = VK_NULL_HANDLE;
        if (!ok(vkCreateImageView(r.device, &vi, nullptr, &view))) return false;
        r.views.push_back(view);
    }

    VkFormat depthFormat = VK_FORMAT_D32_SFLOAT;
    VkFormatProperties depthProperties{};
    vkGetPhysicalDeviceFormatProperties(r.physical, depthFormat, &depthProperties);
    if (!(depthProperties.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT))
        depthFormat = VK_FORMAT_D16_UNORM;
    VkAttachmentDescription attachments[2]{};
    attachments[0].format=r.format; attachments[0].samples=VK_SAMPLE_COUNT_1_BIT;
    attachments[0].loadOp=VK_ATTACHMENT_LOAD_OP_CLEAR; attachments[0].storeOp=VK_ATTACHMENT_STORE_OP_STORE;
    attachments[0].stencilLoadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE; attachments[0].stencilStoreOp=VK_ATTACHMENT_STORE_OP_DONT_CARE;
    attachments[0].initialLayout=VK_IMAGE_LAYOUT_UNDEFINED; attachments[0].finalLayout=VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    attachments[1].format=depthFormat; attachments[1].samples=VK_SAMPLE_COUNT_1_BIT;
    attachments[1].loadOp=VK_ATTACHMENT_LOAD_OP_CLEAR; attachments[1].storeOp=VK_ATTACHMENT_STORE_OP_DONT_CARE;
    attachments[1].stencilLoadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE; attachments[1].stencilStoreOp=VK_ATTACHMENT_STORE_OP_DONT_CARE;
    attachments[1].initialLayout=VK_IMAGE_LAYOUT_UNDEFINED; attachments[1].finalLayout=VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
    VkAttachmentReference colorRef{0,VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkAttachmentReference depthRef{1,VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL};
    VkSubpassDescription subpass{}; subpass.pipelineBindPoint=VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount=1; subpass.pColorAttachments=&colorRef; subpass.pDepthStencilAttachment=&depthRef;
    VkRenderPassCreateInfo rp{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    rp.attachmentCount=2; rp.pAttachments=attachments; rp.subpassCount=1; rp.pSubpasses=&subpass;
    if (!ok(vkCreateRenderPass(r.device,&rp,nullptr,&r.renderPass))) return false;

    VkPhysicalDeviceMemoryProperties depthMemoryProperties{};
    vkGetPhysicalDeviceMemoryProperties(r.physical,&depthMemoryProperties);
    for (size_t i=0;i<r.views.size();++i) {
        VkImageCreateInfo imageInfo{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        imageInfo.imageType=VK_IMAGE_TYPE_2D; imageInfo.format=depthFormat;
        imageInfo.extent={r.extent.width,r.extent.height,1}; imageInfo.mipLevels=1; imageInfo.arrayLayers=1;
        imageInfo.samples=VK_SAMPLE_COUNT_1_BIT; imageInfo.tiling=VK_IMAGE_TILING_OPTIMAL;
        imageInfo.usage=VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        VkImage depthImage=VK_NULL_HANDLE;
        if (!ok(vkCreateImage(r.device,&imageInfo,nullptr,&depthImage))) return false;
        VkMemoryRequirements req{}; vkGetImageMemoryRequirements(r.device,depthImage,&req);
        uint32_t type=UINT32_MAX;
        for(uint32_t m=0;m<depthMemoryProperties.memoryTypeCount;++m)
            if((req.memoryTypeBits&(1u<<m))&&(depthMemoryProperties.memoryTypes[m].propertyFlags&VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)){type=m;break;}
        if(type==UINT32_MAX) for(uint32_t m=0;m<depthMemoryProperties.memoryTypeCount;++m)
            if(req.memoryTypeBits&(1u<<m)){type=m;break;}
        if(type==UINT32_MAX) return false;
        VkMemoryAllocateInfo allocation{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        allocation.allocationSize=req.size; allocation.memoryTypeIndex=type;
        VkDeviceMemory memory=VK_NULL_HANDLE;
        if(!ok(vkAllocateMemory(r.device,&allocation,nullptr,&memory))) return false;
        if(!ok(vkBindImageMemory(r.device,depthImage,memory,0))) return false;
        VkImageViewCreateInfo viewInfo{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        viewInfo.image=depthImage; viewInfo.viewType=VK_IMAGE_VIEW_TYPE_2D; viewInfo.format=depthFormat;
        viewInfo.subresourceRange.aspectMask=VK_IMAGE_ASPECT_DEPTH_BIT;
        viewInfo.subresourceRange.levelCount=1; viewInfo.subresourceRange.layerCount=1;
        VkImageView depthView=VK_NULL_HANDLE;
        if(!ok(vkCreateImageView(r.device,&viewInfo,nullptr,&depthView))) return false;
        r.depthImages.push_back(depthImage); r.depthMemories.push_back(memory); r.depthViews.push_back(depthView);
        VkImageView fbViews[2]={r.views[i],depthView};
        VkFramebufferCreateInfo fi{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
        fi.renderPass=r.renderPass; fi.attachmentCount=2; fi.pAttachments=fbViews;
        fi.width=r.extent.width; fi.height=r.extent.height; fi.layers=1;
        VkFramebuffer fb=VK_NULL_HANDLE;
        if(!ok(vkCreateFramebuffer(r.device,&fi,nullptr,&fb))) return false;
        r.framebuffers.push_back(fb);
    }
    VkDescriptorPoolSize texturePoolSize{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 257};
    VkDescriptorPoolCreateInfo texturePoolInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    texturePoolInfo.flags = VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT;
    texturePoolInfo.maxSets = 257;
    texturePoolInfo.poolSizeCount = 1;
    texturePoolInfo.pPoolSizes = &texturePoolSize;
    if (!ok(vkCreateDescriptorPool(r.device, &texturePoolInfo, nullptr, &r.textureDescriptorPool))) return false;
    VkSamplerCreateInfo samplerInfo{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    samplerInfo.magFilter = VK_FILTER_LINEAR;
    samplerInfo.minFilter = VK_FILTER_LINEAR;
    samplerInfo.mipmapMode = VK_SAMPLER_MIPMAP_MODE_LINEAR;
    samplerInfo.addressModeU = VK_SAMPLER_ADDRESS_MODE_REPEAT;
    samplerInfo.addressModeV = VK_SAMPLER_ADDRESS_MODE_REPEAT;
    samplerInfo.addressModeW = VK_SAMPLER_ADDRESS_MODE_REPEAT;
    samplerInfo.maxLod = 0.0f;
    if (!ok(vkCreateSampler(r.device, &samplerInfo, nullptr, &r.textureSampler))) return false;
    setStatus("Swapchain и render pass созданы; создание vertex buffer и graphics pipeline...");
    if (!createTriangleResources(r)) {
        __android_log_print(ANDROID_LOG_ERROR, "EllaVulkan", "Triangle resources or graphics pipeline creation failed");
        return false;
    }
    if (!createWaterResources(r)) {
        __android_log_print(ANDROID_LOG_ERROR, "EllaVulkan", "Water pipeline resources creation failed");
        return false;
    }

    setStatus("Graphics pipeline создан; создание command buffers и синхронизации...");
    VkCommandPoolCreateInfo pi{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
    pi.queueFamilyIndex = r.queueFamily; pi.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    if (!ok(vkCreateCommandPool(r.device, &pi, nullptr, &r.commandPool))) return false;
    r.commands.resize(count);
    VkCommandBufferAllocateInfo ai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    ai.commandPool = r.commandPool; ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY; ai.commandBufferCount = count;
    if (!ok(vkAllocateCommandBuffers(r.device, &ai, r.commands.data()))) return false;
    VkSemaphoreCreateInfo si{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    if (!ok(vkCreateSemaphore(r.device, &si, nullptr, &r.acquired))) return false;
    // Keep a presentation semaphore per swapchain image to avoid reusing one
    // while the presentation engine may still be waiting on it.
    r.rendered.resize(count, VK_NULL_HANDLE);
    for (uint32_t i = 0; i < count; ++i) {
        if (!ok(vkCreateSemaphore(r.device, &si, nullptr, &r.rendered[i]))) return false;
    }
    VkFenceCreateInfo fence{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO}; fence.flags = VK_FENCE_CREATE_SIGNALED_BIT;
    if (!ok(vkCreateFence(r.device, &fence, nullptr, &r.fence))) return false;
    const uint8_t whitePixel[4] = {255,255,255,255};
    if (!createGpuTexture(r, -1, 1, 1, whitePixel, nullptr, r.fallbackTexture)) return false;
    setStatus("Vulkan готов: swapchain, pipeline, GPU texture descriptors и синхронизация созданы");
    return true;
}

bool createRenderer(Renderer& r, ANativeWindow* window) {
    r.window = window;
    setStatus("Создание Vulkan instance...");
    const char* extensions[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.pApplicationName = "ELLA ENGINE Studio"; app.apiVersion = VK_API_VERSION_1_0;
    VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    ici.pApplicationInfo = &app; ici.enabledExtensionCount = 2; ici.ppEnabledExtensionNames = extensions;
    VkResult instanceResult = vkCreateInstance(&ici, nullptr, &r.instance);
    if (!ok(instanceResult)) { setStatus("ОШИБКА: vkCreateInstance " + std::to_string(instanceResult)); return false; }
    setStatus("Vulkan instance создан; создание Android surface...");
    VkAndroidSurfaceCreateInfoKHR sci{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
    sci.window = window;
    VkResult surfaceResult = vkCreateAndroidSurfaceKHR(r.instance, &sci, nullptr, &r.surface);
    if (!ok(surfaceResult)) { setStatus("ОШИБКА: vkCreateAndroidSurfaceKHR " + std::to_string(surfaceResult)); return false; }
    setStatus("Android surface создан; поиск GPU и graphics/present queue...");

    uint32_t n = 0; vkEnumeratePhysicalDevices(r.instance, &n, nullptr);
    if (!n) return false;
    std::vector<VkPhysicalDevice> devices(n); vkEnumeratePhysicalDevices(r.instance, &n, devices.data());
    for (auto candidate : devices) {
        uint32_t qn = 0; vkGetPhysicalDeviceQueueFamilyProperties(candidate, &qn, nullptr);
        std::vector<VkQueueFamilyProperties> queues(qn); vkGetPhysicalDeviceQueueFamilyProperties(candidate, &qn, queues.data());
        for (uint32_t i = 0; i < qn; ++i) {
            VkBool32 present = VK_FALSE;
            vkGetPhysicalDeviceSurfaceSupportKHR(candidate, i, r.surface, &present);
            if ((queues[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) && present) {
                r.physical = candidate; r.queueFamily = i; break;
            }
        }
        if (r.physical) break;
    }
    if (!r.physical) { setStatus("ОШИБКА: не найден GPU с graphics + present queue"); return false; }    VkPhysicalDeviceProperties selectedProps{};
    vkGetPhysicalDeviceProperties(r.physical, &selectedProps);
    setStatus(std::string("GPU выбран: ") + selectedProps.deviceName + "; создание VkDevice...");
    const float priority = 1.0f;
    VkDeviceQueueCreateInfo qci{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    qci.queueFamilyIndex = r.queueFamily; qci.queueCount = 1; qci.pQueuePriorities = &priority;
    uint32_t extensionCount = 0;
    if (!ok(vkEnumerateDeviceExtensionProperties(r.physical, nullptr, &extensionCount, nullptr))) return false;
    std::vector<VkExtensionProperties> availableExtensions(extensionCount);
    if (!ok(vkEnumerateDeviceExtensionProperties(r.physical, nullptr, &extensionCount, availableExtensions.data()))) return false;
    const bool hasSwapchain = std::any_of(availableExtensions.begin(), availableExtensions.end(),
        [](const VkExtensionProperties& e) { return std::string(e.extensionName) == VK_KHR_SWAPCHAIN_EXTENSION_NAME; });
    if (!hasSwapchain) return false;
    const char* deviceExt[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
    VkDeviceCreateInfo dci{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    dci.queueCreateInfoCount = 1; dci.pQueueCreateInfos = &qci;
    dci.enabledExtensionCount = 1; dci.ppEnabledExtensionNames = deviceExt;
    VkResult deviceResult = vkCreateDevice(r.physical, &dci, nullptr, &r.device);
    if (!ok(deviceResult)) { setStatus("ОШИБКА: vkCreateDevice " + std::to_string(deviceResult)); return false; }
    setStatus("VkDevice создан; инициализация swapchain и графики...");
    vkGetDeviceQueue(r.device, r.queueFamily, 0, &r.queue);
    return createSwapchain(r);
}

bool recreateSwapchain(Renderer& r) {
    if (!r.device) return false;
    if (!ok(vkDeviceWaitIdle(r.device))) return false;
    destroySwapchain(r);
    return createSwapchain(r);
}


bool createGpuTexture(Renderer& r, int objectId, int width, int height,
                      const uint8_t* pixels, const std::vector<uint8_t>* source, GpuTexture& output) {
    (void)objectId;
    if (!r.device || !r.commandPool || !r.textureDescriptorPool || !r.textureSampler ||
        !pixels || width < 1 || height < 1 || width > 128 || height > 128) return false;
    const VkDeviceSize byteSize = static_cast<VkDeviceSize>(width) * static_cast<VkDeviceSize>(height) * 4u;
    VkBuffer staging = VK_NULL_HANDLE;
    VkDeviceMemory stagingMemory = VK_NULL_HANDLE;
    VkBufferCreateInfo bufferInfo{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bufferInfo.size = byteSize;
    bufferInfo.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
    bufferInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    if (!ok(vkCreateBuffer(r.device, &bufferInfo, nullptr, &staging))) return false;
    VkMemoryRequirements stagingReq{};
    vkGetBufferMemoryRequirements(r.device, staging, &stagingReq);
    VkPhysicalDeviceMemoryProperties memoryProperties{};
    vkGetPhysicalDeviceMemoryProperties(r.physical, &memoryProperties);
    uint32_t stagingType = UINT32_MAX;
    for (uint32_t i=0;i<memoryProperties.memoryTypeCount;++i) {
        const auto flags=memoryProperties.memoryTypes[i].propertyFlags;
        if ((stagingReq.memoryTypeBits&(1u<<i)) &&
            (flags&(VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT))==
                (VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) { stagingType=i; break; }
    }
    if (stagingType==UINT32_MAX) { vkDestroyBuffer(r.device,staging,nullptr); return false; }
    VkMemoryAllocateInfo stagingAlloc{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    stagingAlloc.allocationSize=stagingReq.size; stagingAlloc.memoryTypeIndex=stagingType;
    if (!ok(vkAllocateMemory(r.device,&stagingAlloc,nullptr,&stagingMemory)) ||
        !ok(vkBindBufferMemory(r.device,staging,stagingMemory,0))) {
        if(stagingMemory)vkFreeMemory(r.device,stagingMemory,nullptr);
        vkDestroyBuffer(r.device,staging,nullptr); return false;
    }
    void* mapped=nullptr;
    if(!ok(vkMapMemory(r.device,stagingMemory,0,byteSize,0,&mapped))) {
        vkFreeMemory(r.device,stagingMemory,nullptr);vkDestroyBuffer(r.device,staging,nullptr);return false;
    }
    std::memcpy(mapped,pixels,static_cast<size_t>(byteSize));
    vkUnmapMemory(r.device,stagingMemory);

    GpuTexture texture{};
    texture.width=width; texture.height=height; texture.source=source;
    VkImageCreateInfo imageInfo{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    imageInfo.imageType=VK_IMAGE_TYPE_2D; imageInfo.format=VK_FORMAT_R8G8B8A8_UNORM;
    imageInfo.extent={static_cast<uint32_t>(width),static_cast<uint32_t>(height),1};
    imageInfo.mipLevels=1; imageInfo.arrayLayers=1; imageInfo.samples=VK_SAMPLE_COUNT_1_BIT;
    imageInfo.tiling=VK_IMAGE_TILING_OPTIMAL;
    imageInfo.usage=VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT;
    imageInfo.sharingMode=VK_SHARING_MODE_EXCLUSIVE; imageInfo.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED;
    if(!ok(vkCreateImage(r.device,&imageInfo,nullptr,&texture.image))) {
        vkFreeMemory(r.device,stagingMemory,nullptr);vkDestroyBuffer(r.device,staging,nullptr);return false;
    }
    VkMemoryRequirements imageReq{};vkGetImageMemoryRequirements(r.device,texture.image,&imageReq);
    uint32_t imageType=UINT32_MAX;
    for(uint32_t i=0;i<memoryProperties.memoryTypeCount;++i)
        if((imageReq.memoryTypeBits&(1u<<i))&&(memoryProperties.memoryTypes[i].propertyFlags&VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)){imageType=i;break;}
    if(imageType==UINT32_MAX) for(uint32_t i=0;i<memoryProperties.memoryTypeCount;++i)
        if(imageReq.memoryTypeBits&(1u<<i)){imageType=i;break;}
    if(imageType==UINT32_MAX) {
        destroyGpuTexture(r,texture);vkFreeMemory(r.device,stagingMemory,nullptr);vkDestroyBuffer(r.device,staging,nullptr);return false;
    }
    VkMemoryAllocateInfo imageAlloc{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    imageAlloc.allocationSize=imageReq.size;imageAlloc.memoryTypeIndex=imageType;
    if(!ok(vkAllocateMemory(r.device,&imageAlloc,nullptr,&texture.memory)) ||
       !ok(vkBindImageMemory(r.device,texture.image,texture.memory,0))) {
        destroyGpuTexture(r,texture);vkFreeMemory(r.device,stagingMemory,nullptr);vkDestroyBuffer(r.device,staging,nullptr);return false;
    }
    VkCommandBufferAllocateInfo commandAlloc{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    commandAlloc.commandPool=r.commandPool;commandAlloc.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY;commandAlloc.commandBufferCount=1;
    VkCommandBuffer command=VK_NULL_HANDLE;
    if(!ok(vkAllocateCommandBuffers(r.device,&commandAlloc,&command))) {
        destroyGpuTexture(r,texture);vkFreeMemory(r.device,stagingMemory,nullptr);vkDestroyBuffer(r.device,staging,nullptr);return false;
    }
    VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    begin.flags=VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    bool recorded=ok(vkBeginCommandBuffer(command,&begin));
    if(recorded) {
        VkImageMemoryBarrier toTransfer{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        toTransfer.srcAccessMask=0;toTransfer.dstAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;
        toTransfer.oldLayout=VK_IMAGE_LAYOUT_UNDEFINED;toTransfer.newLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        toTransfer.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;toTransfer.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;
        toTransfer.image=texture.image;toTransfer.subresourceRange.aspectMask=VK_IMAGE_ASPECT_COLOR_BIT;
        toTransfer.subresourceRange.levelCount=1;toTransfer.subresourceRange.layerCount=1;
        vkCmdPipelineBarrier(command,VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,0,nullptr,0,nullptr,1,&toTransfer);
        VkBufferImageCopy copy{};copy.imageSubresource.aspectMask=VK_IMAGE_ASPECT_COLOR_BIT;
        copy.imageSubresource.layerCount=1;copy.imageExtent={static_cast<uint32_t>(width),static_cast<uint32_t>(height),1};
        vkCmdCopyBufferToImage(command,staging,texture.image,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,1,&copy);
        VkImageMemoryBarrier toShader{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        toShader.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;toShader.dstAccessMask=VK_ACCESS_SHADER_READ_BIT;
        toShader.oldLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;toShader.newLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
        toShader.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;toShader.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;
        toShader.image=texture.image;toShader.subresourceRange=toTransfer.subresourceRange;
        vkCmdPipelineBarrier(command,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,0,0,nullptr,0,nullptr,1,&toShader);
        recorded=ok(vkEndCommandBuffer(command));
    }
    VkResult submitted=VK_ERROR_INITIALIZATION_FAILED;
    if(recorded) {
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};submit.commandBufferCount=1;submit.pCommandBuffers=&command;
        if(ok(vkQueueSubmit(r.queue,1,&submit,VK_NULL_HANDLE))) submitted=vkQueueWaitIdle(r.queue);
    }
    vkFreeCommandBuffers(r.device,r.commandPool,1,&command);
    vkFreeMemory(r.device,stagingMemory,nullptr);vkDestroyBuffer(r.device,staging,nullptr);
    if(!ok(submitted)) { destroyGpuTexture(r,texture); return false; }

    VkImageViewCreateInfo viewInfo{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    viewInfo.image=texture.image;viewInfo.viewType=VK_IMAGE_VIEW_TYPE_2D;viewInfo.format=VK_FORMAT_R8G8B8A8_UNORM;
    viewInfo.subresourceRange.aspectMask=VK_IMAGE_ASPECT_COLOR_BIT;viewInfo.subresourceRange.levelCount=1;viewInfo.subresourceRange.layerCount=1;
    if(!ok(vkCreateImageView(r.device,&viewInfo,nullptr,&texture.view))) {destroyGpuTexture(r,texture);return false;}
    VkDescriptorSetAllocateInfo setAlloc{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
    setAlloc.descriptorPool=r.textureDescriptorPool;setAlloc.descriptorSetCount=1;setAlloc.pSetLayouts=&r.textureSetLayout;
    if(!ok(vkAllocateDescriptorSets(r.device,&setAlloc,&texture.descriptor))) {destroyGpuTexture(r,texture);return false;}
    VkDescriptorImageInfo imageDescriptor{};imageDescriptor.sampler=r.textureSampler;
    imageDescriptor.imageView=texture.view;imageDescriptor.imageLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
    write.dstSet=texture.descriptor;write.dstBinding=0;write.descriptorCount=1;
    write.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;write.pImageInfo=&imageDescriptor;
    vkUpdateDescriptorSets(r.device,1,&write,0,nullptr);
    output=texture;
    return true;
}

bool syncGpuTextures(Renderer& r) {
    // Snapshot only texture metadata and shared pixel ownership. Copying SceneObject here
    // also deep-copies every custom mesh, even though texture sync never reads that geometry.
    struct TextureSnapshot {
        int id;
        int width;
        int height;
        bool hasUvs;
        std::shared_ptr<const std::vector<uint8_t>> pixels;
    };
    std::vector<TextureSnapshot> textures;
    {
        std::lock_guard<std::mutex> lock(g_sceneMutex);
        textures.reserve(g_sceneObjects.size());
        for (const auto& object : g_sceneObjects) {
            textures.push_back({object.id, object.textureWidth, object.textureHeight,
                                object.customHasUvs, object.textureRgba});
        }
    }
    std::unordered_map<int,bool> live;
    for(const auto& texture:textures) {
        const bool valid=texture.hasUvs && texture.width>0 && texture.height>0 &&
            texture.width<=128 && texture.height<=128 && texture.pixels &&
            texture.pixels->size()==static_cast<size_t>(texture.width)*static_cast<size_t>(texture.height)*4u;
        if(!valid) continue;
        live[texture.id]=true;
        const auto* source=texture.pixels.get();
        const auto found=r.textures.find(texture.id);
        if(found!=r.textures.end() && found->second.source==source &&
           found->second.width==texture.width && found->second.height==texture.height) continue;
        if(!ok(vkDeviceWaitIdle(r.device))) return false;
        if(found!=r.textures.end()) { destroyGpuTexture(r,found->second);r.textures.erase(found); }
        GpuTexture uploaded{};
        if(!createGpuTexture(r,texture.id,texture.width,texture.height,
                             texture.pixels->data(),source,uploaded)) return false;
        r.textures.emplace(texture.id,std::move(uploaded));
    }
    for(auto it=r.textures.begin();it!=r.textures.end();) {
        if(live.find(it->first)==live.end()) {
            if(!ok(vkDeviceWaitIdle(r.device))) return false;
            destroyGpuTexture(r,it->second);it=r.textures.erase(it);
        } else ++it;
    }
    return true;
}

void destroyRenderer(Renderer& r) {
    if (r.device) {
        destroySwapchain(r);
        vkDestroyDevice(r.device, nullptr);
    }
    if (r.surface && r.instance) vkDestroySurfaceKHR(r.instance, r.surface, nullptr);
    if (r.instance) vkDestroyInstance(r.instance, nullptr);
    if (r.window) ANativeWindow_release(r.window);
    r = Renderer{};
}
} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeCreateSurface(JNIEnv* env, jobject, jobject surface) {
    auto* window = ANativeWindow_fromSurface(env, surface);
    if (!window) { setStatus("ОШИБКА: Android не предоставил ANativeWindow"); return JNI_FALSE; }
    destroyRenderer(g_renderer);
    const bool created = createRenderer(g_renderer, window);
    if (!created) {
        std::string lastStatus;
        { std::lock_guard<std::mutex> lock(g_statusMutex); lastStatus = g_status; }
        setStatus("ОШИБКА ИНИЦИАЛИЗАЦИИ: " + lastStatus);
        destroyRenderer(g_renderer);
        return JNI_FALSE;
    }
    g_waterEpoch = std::chrono::steady_clock::now();
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeRenderFrame(JNIEnv*, jobject) {
    Renderer& renderer = g_renderer;
    if (!renderer.device || renderer.commands.empty()) return JNI_FALSE;
    VkResult waitResult = vkWaitForFences(renderer.device, 1, &renderer.fence, VK_TRUE, 100000000ULL);
    if (!ok(waitResult)) { setStatus("ОШИБКА кадра: vkWaitForFences " + std::to_string(waitResult)); return JNI_FALSE; }
    float viewportAspect;
    { std::lock_guard<std::mutex> lock(g_cameraMutex); viewportAspect = g_viewportAspect; }
    bool waterEnabled = false;
    float waterLevel = -0.35f, waterSea = 1.0f / 3.0f, waterTsunami = 0.0f, waterCenter = -160.0f;
    float raftInfluence[4] = {0.0f, 0.0f, 1.0f, 0.0f};
    { std::lock_guard<std::mutex> lock(g_sceneMutex);
      waterEnabled = g_waterEnabled; waterLevel = g_waterLevel; waterSea = g_waterSea;
      waterTsunami = g_waterTsunami; waterCenter = g_waterCenter;
      for (int i = 0; i < 4; ++i) raftInfluence[i] = g_raftInfluence[i]; }
    std::vector<DrawBatch> drawBatches;
    auto updatedVertices = cubeVertices(viewportAspect, &drawBatches);
    uint32_t particleFirst = 0, particleCount = 0;
    {
        std::lock_guard<std::mutex> lock(g_particleMutex);
        const float now = std::chrono::duration<float>(std::chrono::steady_clock::now().time_since_epoch()).count();
        static float lastParticleTime = now;
        const float pdt = std::clamp(now - lastParticleTime, 0.0f, 0.05f);
        lastParticleTime = now;
        float pyaw, ppitch, pzoom, pcx, pcy, pcz, paspect; bool portho;
        { std::lock_guard<std::mutex> lock(g_cameraMutex);
          pyaw = g_yaw; ppitch = g_pitch; pzoom = g_zoom; portho = g_cameraOrtho;
          pcx = g_cameraX; pcy = g_cameraY; pcz = g_cameraZ; paspect = g_viewportAspect; }
        const float cy = std::cos(pyaw), sy = std::sin(pyaw), cp = std::cos(ppitch), sp = std::sin(ppitch);
        const float rightX = cy, rightZ = -sy;
        const float upX = -sp * sy, upY = cp, upZ = -sp * cy;
        constexpr float nearPlane = 0.12f, farPlane = 500.0f;
        const float orthoHalfH = 5.0f / pzoom;
        auto project = [&](float wx, float wy, float wz, float out[3]) {
            const float x = wx - pcx, y = wy - pcy, z = wz - pcz;
            const float rx = x * cy - z * sy, rz = x * sy + z * cy;
            const float ry = y * cp - rz * sp, rz2 = y * sp + rz * cp;
            const float depth = -rz2;
            if (depth < nearPlane || depth > farPlane) { out[0] = 0; out[1] = 0; out[2] = 2; return; }
            if (portho) {
                out[0] = rx / (orthoHalfH * paspect); out[1] = -ry / orthoHalfH;
                out[2] = (depth - nearPlane) / (farPlane - nearPlane);
            } else {
                out[0] = rx * 1.55f / (depth * paspect); out[1] = -ry * 1.55f / depth;
                out[2] = farPlane / (farPlane - nearPlane) - farPlane * nearPlane / ((farPlane - nearPlane) * depth);
            }
        };
        for (auto it = g_particles.begin(); it != g_particles.end();) {
            it->life -= pdt;
            if (it->life <= 0.0f) { it = g_particles.erase(it); continue; }
            it->vy -= 5.9f * pdt;
            it->vx *= 1.0f - 1.6f * pdt; it->vz *= 1.0f - 1.6f * pdt;
            it->x += it->vx * pdt; it->y += it->vy * pdt; it->z += it->vz * pdt;
            ++it;
        }
        particleFirst = static_cast<uint32_t>(updatedVertices.size());
        constexpr float foam[3] = {0.84f, 0.90f, 0.89f};
        constexpr float fogHorizon[3] = {0.62f, 0.74f, 0.74f};
        const float cornerX[4] = {-1, 1, 1, -1}, cornerY[4] = {-1, -1, 1, 1};
        const int order[6] = {0, 1, 2, 0, 2, 3};
        for (const auto& p : g_particles) {
            if (updatedVertices.size() + 6u > 256u * 2048u) break;
            const float depth = (p.x - pcx) * (-cp * sy) + (p.y - pcy) * (-sp) + (p.z - pcz) * (-cp * cy);
            if (depth < nearPlane || depth > farPlane) continue;
            const float u01 = p.life / p.maxLife;
            const float size = p.size * (0.4f + 0.6f * u01);
            const float fog = 1.0f - std::exp(-depth * 0.022f);
            float col[3];
            for (int ch = 0; ch < 3; ++ch)
                col[ch] = painterlyChannel(foam[ch] * (0.5f + 0.5f * u01) * (1.0f - fog) + fogHorizon[ch] * fog);
            float projected[4][3];
            bool visible = true;
            for (int c = 0; c < 4; ++c) {
                project(p.x + rightX * size * cornerX[c] + upX * size * cornerY[c],
                        p.y + upY * size * cornerY[c],
                        p.z + rightZ * size * cornerX[c] + upZ * size * cornerY[c], projected[c]);
                if (projected[c][2] > 1.5f) visible = false;
            }
            if (!visible) continue;
            for (int k = 0; k < 6; ++k) {
                Vertex v{};
                const int c = order[k];
                v.position[0] = projected[c][0]; v.position[1] = projected[c][1]; v.position[2] = projected[c][2];
                for (int ch = 0; ch < 3; ++ch) v.color[ch] = col[ch];
                v.uvData[0] = cornerX[c]; v.uvData[1] = cornerY[c]; v.uvData[2] = 0.85f * u01;
                updatedVertices.push_back(v);
            }
        }
        particleCount = static_cast<uint32_t>(updatedVertices.size()) - particleFirst;
    }
    if (updatedVertices.size() > 256u * 2048u) {
        setStatus("ОШИБКА кадра: превышена ёмкость vertex buffer до acquire");
        return JNI_FALSE;
    }
    void* mappedVertices = nullptr;
    if (!ok(vkMapMemory(renderer.device, renderer.vertexMemory, 0,
                        sizeof(Vertex) * updatedVertices.size(), 0, &mappedVertices))) {
        setStatus("ОШИБКА кадра: vkMapMemory vertex buffer");
        return JNI_FALSE;
    }
    std::copy(updatedVertices.begin(), updatedVertices.end(), static_cast<Vertex*>(mappedVertices));
    vkUnmapMemory(renderer.device, renderer.vertexMemory);
    if (!syncGpuTextures(renderer)) {
        setStatus("ОШИБКА: не удалось синхронизировать GPU-текстуры");
        return JNI_FALSE;
    }
    uint32_t index = 0;
    VkResult acquire = vkAcquireNextImageKHR(renderer.device, renderer.swapchain, 100000000ULL, renderer.acquired, VK_NULL_HANDLE, &index);
    if (acquire == VK_ERROR_OUT_OF_DATE_KHR) {
        return recreateSwapchain(renderer) ? JNI_FALSE : JNI_FALSE;
    }
    if (acquire != VK_SUCCESS && acquire != VK_SUBOPTIMAL_KHR) { setStatus("ОШИБКА кадра: vkAcquireNextImageKHR " + std::to_string(acquire)); return JNI_FALSE; }
    VkResult resetFenceResult = vkResetFences(renderer.device, 1, &renderer.fence);
    if (!ok(resetFenceResult)) { setStatus("ОШИБКА кадра: vkResetFences " + std::to_string(resetFenceResult)); return JNI_FALSE; }
    VkCommandBuffer cmd = renderer.commands[index];
    VkResult resetCommandResult = vkResetCommandBuffer(cmd, 0);
    if (!ok(resetCommandResult)) { setStatus("ОШИБКА кадра: vkResetCommandBuffer " + std::to_string(resetCommandResult)); return JNI_FALSE; }
    VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    VkResult beginResult = vkBeginCommandBuffer(cmd, &begin);
    if (!ok(beginResult)) { setStatus("ОШИБКА кадра: vkBeginCommandBuffer " + std::to_string(beginResult)); return JNI_FALSE; }
    // Vertex data and texture uploads are prepared before acquiring a swapchain image.
    VkClearValue clears[2]{}; clears[0].color = {{0.42f, 0.68f, 0.88f, 1.0f}};
    // With water on, match the clear colour to the shader's gamma-corrected fog horizon
    // so the fogged surface edge blends into the sky instead of showing a seam.
    if (waterEnabled) clears[0].color = {{0.7776f, 0.8534f, 0.8534f, 1.0f}};
    clears[1].depthStencil = {1.0f, 0};
    VkRenderPassBeginInfo pass{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
    pass.renderPass = renderer.renderPass; pass.framebuffer = renderer.framebuffers[index];
    pass.renderArea.extent = renderer.extent; pass.clearValueCount = 2; pass.pClearValues = clears;
    vkCmdBeginRenderPass(cmd, &pass, VK_SUBPASS_CONTENTS_INLINE);
    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, renderer.pipeline);
    const VkDeviceSize vertexOffset = 0;
    vkCmdBindVertexBuffers(cmd, 0, 1, &renderer.vertexBuffer, &vertexOffset);
    // Bind a per-object sampled image; untextured objects use a 1x1 white fallback.
    for (const DrawBatch& batch : drawBatches) {
        if (batch.objectId == -2) continue;
        const auto found = renderer.textures.find(batch.objectId);
        const VkDescriptorSet descriptor = batch.textured && found != renderer.textures.end()
            ? found->second.descriptor : renderer.fallbackTexture.descriptor;
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, renderer.pipelineLayout,
                                0, 1, &descriptor, 0, nullptr);
        vkCmdDraw(cmd, batch.vertexCount, 1, batch.firstVertex, 0);
    }
    if (waterEnabled && renderer.waterPipeline && renderer.waterIndexCount > 0) {
        float yaw, pitch, zoom, cameraX, cameraY, cameraZ, aspect; bool ortho;
        { std::lock_guard<std::mutex> lock(g_cameraMutex);
          yaw = g_yaw; pitch = g_pitch; zoom = g_zoom; ortho = g_cameraOrtho;
          cameraX = g_cameraX; cameraY = g_cameraY; cameraZ = g_cameraZ; aspect = g_viewportAspect; }
        const float cy = std::cos(yaw), sy = std::sin(yaw), cp = std::cos(pitch), sp = std::sin(pitch);
        constexpr float focal = 1.55f, nearPlane = 0.12f, farPlane = 500.0f;
        // Same view rotation and perspective divide as the CPU scene pipeline, expressed as a matrix.
        const float view[16] = {
            cy, 0.0f, -sy, -cy*cameraX + sy*cameraZ,
            -sp*sy, cp, -sp*cy, sp*sy*cameraX - cp*cameraY + sp*cy*cameraZ,
            cp*sy, sp, cp*cy, -(cp*sy*cameraX + sp*cameraY + cp*cy*cameraZ),
            0.0f, 0.0f, 0.0f, 1.0f
        };
        const float depthScale = -farPlane / (farPlane - nearPlane);
        const float depthBias = -farPlane * nearPlane / (farPlane - nearPlane);
        const float orthoHalfH = 5.0f / zoom;
        float clip[16];
        for (int col = 0; col < 4; ++col) {
            if (ortho) {
                clip[0*4+col] = view[0*4+col] / (orthoHalfH * aspect);
                clip[1*4+col] = -view[1*4+col] / orthoHalfH;
                clip[2*4+col] = (-view[2*4+col] - nearPlane * view[3*4+col]) / (farPlane - nearPlane);
                clip[3*4+col] = view[3*4+col];
            } else {
                clip[0*4+col] = (focal / aspect) * view[0*4+col];
                clip[1*4+col] = -focal * view[1*4+col];
                clip[2*4+col] = depthScale * view[2*4+col] + depthBias * view[3*4+col];
                clip[3*4+col] = -view[2*4+col];
            }
        }
        WaterUniforms uniforms{};
        for (int col = 0; col < 4; ++col)
            for (int row = 0; row < 4; ++row)
                uniforms.viewProj[col*4+row] = clip[row*4+col];
        uniforms.camPos[0] = cameraX; uniforms.camPos[1] = cameraY; uniforms.camPos[2] = cameraZ;
        // Sun placed ahead of the default Studio camera so the glint path reads like the reference view.
        const float sunLength = std::sqrt(0.35f*0.35f + 0.30f*0.30f + 0.88f*0.88f);
        uniforms.sunDir[0] = -0.35f / sunLength; uniforms.sunDir[1] = 0.30f / sunLength; uniforms.sunDir[2] = -0.88f / sunLength;
        // Continuous time: wrapping it broke phase continuity whenever seaState scaled wave speeds.
        const float elapsed = std::chrono::duration<float>(std::chrono::steady_clock::now() - g_waterEpoch).count();
        uniforms.time = elapsed;
        uniforms.level = waterLevel;
        uniforms.gridOrigin[0] = cameraX; uniforms.gridOrigin[1] = cameraZ;
        uniforms.seaState = waterSea;
        uniforms.tsunami = waterTsunami;
        uniforms.tsunamiCenter = waterCenter;
        for (int i = 0; i < 4; ++i) uniforms.raftInfluence[i] = raftInfluence[i];
        void* mappedUniforms = nullptr;
        if (ok(vkMapMemory(renderer.device, renderer.waterUniformMemory, 0, sizeof(WaterUniforms), 0, &mappedUniforms))) {
            std::memcpy(mappedUniforms, &uniforms, sizeof(WaterUniforms));
            vkUnmapMemory(renderer.device, renderer.waterUniformMemory);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, renderer.waterPipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, renderer.waterPipelineLayout,
                                    0, 1, &renderer.waterDescriptorSet, 0, nullptr);
            const VkDeviceSize waterOffset = 0;
            vkCmdBindVertexBuffers(cmd, 0, 1, &renderer.waterVertexBuffer, &waterOffset);
            vkCmdBindIndexBuffer(cmd, renderer.waterIndexBuffer, 0, VK_INDEX_TYPE_UINT32);
            vkCmdDrawIndexed(cmd, renderer.waterIndexCount, 1, 0, 0, 0);
        }
    }
    if (particleCount > 0 && renderer.particlePipeline) {
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, renderer.particlePipeline);
        vkCmdBindVertexBuffers(cmd, 0, 1, &renderer.vertexBuffer, &vertexOffset);
        vkCmdDraw(cmd, particleCount, 1, particleFirst, 0);
    }
    vkCmdEndRenderPass(cmd);
    if (!ok(vkEndCommandBuffer(cmd))) return VK_FALSE;
    const VkPipelineStageFlags stage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    submit.waitSemaphoreCount = 1; submit.pWaitSemaphores = &renderer.acquired;
    submit.pWaitDstStageMask = &stage; submit.commandBufferCount = 1; submit.pCommandBuffers = &cmd;
    const VkSemaphore renderFinished = renderer.rendered[index];
    submit.signalSemaphoreCount = 1; submit.pSignalSemaphores = &renderFinished;
    if (!ok(vkQueueSubmit(renderer.queue, 1, &submit, renderer.fence))) return VK_FALSE;
    VkPresentInfoKHR present{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    present.waitSemaphoreCount = 1; present.pWaitSemaphores = &renderFinished;
    present.swapchainCount = 1; present.pSwapchains = &renderer.swapchain; present.pImageIndices = &index;
    const VkResult result = vkQueuePresentKHR(renderer.queue, &present);
    if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR || acquire == VK_SUBOPTIMAL_KHR) {
        recreateSwapchain(renderer);
        return JNI_FALSE;
    }
    if (result != VK_SUCCESS) { setStatus("ОШИБКА кадра: vkQueuePresentKHR " + std::to_string(result)); return JNI_FALSE; }
    setStatus("vkQueuePresentKHR: VK_SUCCESS · кадр поставлен в очередь отображения");
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetCamera(JNIEnv*, jobject, jfloat yaw, jfloat pitch, jfloat zoom) {
    std::lock_guard<std::mutex> lock(g_cameraMutex);
    g_yaw = yaw;
    g_pitch = std::clamp(static_cast<float>(pitch), -1.35f, 1.35f);
    g_zoom = std::clamp(static_cast<float>(zoom), 0.15f, 8.0f);
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetCameraPosition(JNIEnv*, jobject, jfloat x, jfloat y, jfloat z) {
    std::lock_guard<std::mutex> lock(g_cameraMutex);
    g_cameraX=std::clamp(static_cast<float>(x),-100.0f,100.0f);
    g_cameraY=std::clamp(static_cast<float>(y),-100.0f,100.0f);
    g_cameraZ=std::clamp(static_cast<float>(z),-100.0f,100.0f);
}


extern "C" JNIEXPORT jint JNICALL
Java_com_ella_ai_NativeEngineBridge_nativePickObject(JNIEnv*, jobject, jfloat ndcX, jfloat ndcY) {
    float yaw,pitch,cameraX,cameraY,cameraZ;
    { std::lock_guard<std::mutex> lock(g_cameraMutex); yaw=g_yaw; pitch=g_pitch; cameraX=g_cameraX; cameraY=g_cameraY; cameraZ=g_cameraZ; }
    const float cy=std::cos(yaw),sy=std::sin(yaw),cp=std::cos(pitch),sp=std::sin(pitch);
    float viewportAspect;
    { std::lock_guard<std::mutex> lock(g_cameraMutex); viewportAspect=g_viewportAspect; }
    const float viewDirX=ndcX*viewportAspect/1.55f,viewDirY=-ndcY/1.55f,viewDirZ=-1.0f;
    auto inverseCamera=[&](float vx,float vy,float vz,float& wx,float& wy,float& wz) {
        const float rz=-vy*sp+vz*cp;
        wx=vx*cy+rz*sy; wy=vy*cp+vz*sp; wz=-vx*sy+rz*cy;
    };
    float dx,dy,dz;
    inverseCamera(viewDirX,viewDirY,viewDirZ,dx,dy,dz);
    std::vector<SceneObject> objects;
    { std::lock_guard<std::mutex> lock(g_sceneMutex); objects=g_sceneObjects; }
    static const std::array<std::vector<MeshTriangle>,4> primitiveMeshes=[] {
        std::array<std::vector<MeshTriangle>,4> meshes;
        for(int type=0;type<4;++type) meshes[static_cast<size_t>(type)]=buildPrimitiveMesh(type);
        return meshes;
    }();
    float closest=1.0e30f; int pickedId=-1;
    for(const auto& object:objects) {
        const auto& t=object.transform;
        const float cx=std::cos(t.rotationX),sx=std::sin(t.rotationX);
        const float oy=std::cos(t.rotationY),syObj=std::sin(t.rotationY);
        const float cz=std::cos(t.rotationZ),sz=std::sin(t.rotationZ);
        const float inv=1.0f/t.scale;
        auto inverseObject=[&](float wx,float wy,float wz,bool point,float out[3]){
            const float px=point?wx-t.x:wx,py=point?wy-t.y:wy,pz=point?wz-t.z:wz;
            const float x1=px*cz+py*sz,y1=-px*sz+py*cz;
            const float x2=x1*oy-pz*syObj,z2=x1*syObj+pz*oy;
            out[0]=x2*inv;out[1]=(y1*cx+z2*sx)*inv;out[2]=(-y1*sx+z2*cx)*inv;
        };
        float lo[3],ld[3];
        inverseObject(cameraX,cameraY,cameraZ,true,lo);
        inverseObject(dx,dy,dz,false,ld);
        const auto& mesh=object.customMesh.empty()
            ? primitiveMeshes[static_cast<size_t>(std::clamp(object.meshType,0,3))]
            : object.customMesh;
        for(const auto& triangle:mesh) {
            const auto& a=triangle[0].position;
            const auto& b=triangle[1].position;
            const auto& c=triangle[2].position;
            const float e1x=b[0]-a[0],e1y=b[1]-a[1],e1z=b[2]-a[2];
            const float e2x=c[0]-a[0],e2y=c[1]-a[1],e2z=c[2]-a[2];
            const float px=ld[1]*e2z-ld[2]*e2y;
            const float py=ld[2]*e2x-ld[0]*e2z;
            const float pz=ld[0]*e2y-ld[1]*e2x;
            const float determinant=e1x*px+e1y*py+e1z*pz;
            if(std::fabs(determinant)<1.0e-8f) continue;
            const float invDet=1.0f/determinant;
            const float tx=lo[0]-a[0],ty=lo[1]-a[1],tz=lo[2]-a[2];
            const float u=(tx*px+ty*py+tz*pz)*invDet;
            if(u<0.0f||u>1.0f) continue;
            const float qx=ty*e1z-tz*e1y,qy=tz*e1x-tx*e1z,qz=tx*e1y-ty*e1x;
            const float v=(ld[0]*qx+ld[1]*qy+ld[2]*qz)*invDet;
            if(v<0.0f||u+v>1.0f) continue;
            const float distance=(e2x*qx+e2y*qy+e2z*qz)*invDet;
            if(distance>1.0e-5f&&distance<closest) { closest=distance; pickedId=object.id; }
        }
    }
    if(pickedId>=0) { std::lock_guard<std::mutex> lock(g_sceneMutex); g_selectedObjectId=pickedId; g_selectedObjectIds={pickedId}; }
    return pickedId;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetActiveObject(JNIEnv*, jobject, jint objectId) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    const auto found = std::find_if(g_sceneObjects.begin(), g_sceneObjects.end(),
        [objectId](const SceneObject& object) { return object.id == objectId; });
    if (objectId == -1 || found != g_sceneObjects.end()) {
        g_selectedObjectId = objectId;
        g_selectedObjectIds.clear();
        if (objectId >= 0) g_selectedObjectIds.push_back(objectId);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetActiveObjects(JNIEnv* env, jobject, jintArray objectIds) {
    if (objectIds == nullptr) return;
    const jsize count = env->GetArrayLength(objectIds);
    if (count < 0 || count > 256) return;
    std::vector<jint> requested(static_cast<size_t>(count));
    if (count > 0) env->GetIntArrayRegion(objectIds, 0, count, requested.data());
    if (env->ExceptionCheck()) { env->ExceptionClear(); return; }
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    g_selectedObjectIds.clear();
    for (jint id : requested) {
        const auto found = std::find_if(g_sceneObjects.begin(), g_sceneObjects.end(), [id](const SceneObject& object) { return object.id == id; });
        if (found != g_sceneObjects.end() && std::find(g_selectedObjectIds.begin(), g_selectedObjectIds.end(), id) == g_selectedObjectIds.end())
            g_selectedObjectIds.push_back(id);
    }
    g_selectedObjectId = g_selectedObjectIds.empty() ? -1 : g_selectedObjectIds.front();
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetContactObject(JNIEnv*, jobject, jint objectId) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    const auto found=std::find_if(g_sceneObjects.begin(),g_sceneObjects.end(),[objectId](const SceneObject& object){return object.id==objectId;});
    g_contactObjectId=(found!=g_sceneObjects.end())?objectId:-1;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeClearScene(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    g_sceneObjects.clear();
    g_selectedObjectId = -1;
    g_selectedObjectIds.clear();
    g_contactObjectId = -1;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeAddObject(JNIEnv*, jobject, jint objectId,
        jfloat x, jfloat y, jfloat z, jfloat scale, jint meshType) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    if (objectId < 0 || g_sceneObjects.size() >= 256) return JNI_FALSE;
    const auto found = std::find_if(g_sceneObjects.begin(), g_sceneObjects.end(),
        [objectId](const SceneObject& object) { return object.id == objectId; });
    if (found != g_sceneObjects.end()) return JNI_FALSE;
    ObjectTransform transform{};
    transform.x = std::clamp(static_cast<float>(x), -5.0f, 5.0f);
    transform.y = std::clamp(static_cast<float>(y), -5.0f, 5.0f);
    transform.z = std::clamp(static_cast<float>(z), -5.0f, 5.0f);
    transform.scale = std::clamp(static_cast<float>(scale), 0.10f, 4.0f);
    g_sceneObjects.push_back({objectId, transform, std::clamp(static_cast<int>(meshType), 0, 3)});
    g_selectedObjectId = objectId;
    g_selectedObjectIds = {objectId};
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetObjectMesh(JNIEnv* env, jobject, jint objectId,
        jfloatArray positionArray, jintArray indexArray, jfloatArray normalArray, jfloatArray uvArray) {
    if (positionArray == nullptr || indexArray == nullptr) return JNI_FALSE;
    const jsize positionCount = env->GetArrayLength(positionArray);
    const jsize indexCount = env->GetArrayLength(indexArray);
    const jsize normalCount = normalArray == nullptr ? 0 : env->GetArrayLength(normalArray);
    const jsize uvCount = uvArray == nullptr ? 0 : env->GetArrayLength(uvArray);
    const jsize vertexCount = positionCount / 3;
    if (normalCount != 0 && normalCount != positionCount) return JNI_FALSE;
    if (uvCount != 0 && uvCount != vertexCount * 2) return JNI_FALSE;
    if (positionCount < 9 || positionCount % 3 != 0 ||
        positionCount > 65536 * 3 || indexCount < 3 || indexCount % 3 != 0 ||
        indexCount > 32768) return JNI_FALSE;
    std::vector<jfloat> positions(static_cast<size_t>(positionCount));
    std::vector<jint> indices(static_cast<size_t>(indexCount));
    std::vector<jfloat> normals(static_cast<size_t>(normalCount));
    std::vector<jfloat> uvs(static_cast<size_t>(uvCount));
    env->GetFloatArrayRegion(positionArray, 0, positionCount, positions.data());
    env->GetIntArrayRegion(indexArray, 0, indexCount, indices.data());
    if (normalCount > 0) env->GetFloatArrayRegion(normalArray, 0, normalCount, normals.data());
    if (uvCount > 0) env->GetFloatArrayRegion(uvArray, 0, uvCount, uvs.data());
    if (env->ExceptionCheck()) { env->ExceptionClear(); return JNI_FALSE; }
    for (const float value : positions) if (!std::isfinite(value)) return JNI_FALSE;
    for (const float value : normals) if (!std::isfinite(value)) return JNI_FALSE;
    for (const float value : uvs) if (!std::isfinite(value)) return JNI_FALSE;
    std::vector<MeshTriangle> triangles;
    triangles.reserve(static_cast<size_t>(indexCount / 3));
    for (jsize i = 0; i < indexCount; i += 3) {
        MeshTriangle triangle{};
        std::array<std::array<float,3>,3> trianglePositions{};
        for (int corner = 0; corner < 3; ++corner) {
            const jint vertexIndex = indices[static_cast<size_t>(i + corner)];
            if (vertexIndex < 0 || vertexIndex >= positionCount / 3) return JNI_FALSE;
            for (int axis = 0; axis < 3; ++axis) {
                const size_t source=static_cast<size_t>(vertexIndex)*3u+static_cast<size_t>(axis);
                trianglePositions[static_cast<size_t>(corner)][static_cast<size_t>(axis)]=positions[source];
                triangle[static_cast<size_t>(corner)].position[static_cast<size_t>(axis)]=positions[source];
            }
        }
        const auto& a=trianglePositions[0];const auto& b=trianglePositions[1];const auto& c=trianglePositions[2];
        const std::array<float,3> ab{b[0]-a[0],b[1]-a[1],b[2]-a[2]},ac{c[0]-a[0],c[1]-a[1],c[2]-a[2]};
        std::array<float,3> faceNormal{ab[1]*ac[2]-ab[2]*ac[1],ab[2]*ac[0]-ab[0]*ac[2],ab[0]*ac[1]-ab[1]*ac[0]};
        const float faceLength=std::sqrt(faceNormal[0]*faceNormal[0]+faceNormal[1]*faceNormal[1]+faceNormal[2]*faceNormal[2]);
        if(faceLength>1e-8f) for(float& component:faceNormal) component/=faceLength;
        for(int corner=0;corner<3;++corner) {
            const jint vertexIndex=indices[static_cast<size_t>(i+corner)];
            for(int axis=0;axis<3;++axis) {
                const size_t source=static_cast<size_t>(vertexIndex)*3u+static_cast<size_t>(axis);
                triangle[static_cast<size_t>(corner)].normal[static_cast<size_t>(axis)]=normalCount>0?normals[source]:faceNormal[static_cast<size_t>(axis)];
            }
            const auto& n=triangle[static_cast<size_t>(corner)].normal;
            if(std::sqrt(n[0]*n[0]+n[1]*n[1]+n[2]*n[2])<1e-8f) return JNI_FALSE;
            if(uvCount>0) {
                const size_t uvSource=static_cast<size_t>(vertexIndex)*2u;
                triangle[static_cast<size_t>(corner)].uv[0]=uvs[uvSource];
                triangle[static_cast<size_t>(corner)].uv[1]=uvs[uvSource+1u];
            }
        }
        triangles.push_back(triangle);
    }
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    const auto found = std::find_if(g_sceneObjects.begin(), g_sceneObjects.end(),
        [objectId](const SceneObject& object) { return object.id == objectId; });
    if (found == g_sceneObjects.end()) return JNI_FALSE;
    found->customMesh = std::move(triangles);
    found->customHasUvs = uvCount > 0;
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetObjectTexture(JNIEnv* env, jobject, jint objectId, jint width, jint height, jbyteArray rgbaArray) {
    if (rgbaArray == nullptr || width < 1 || height < 1 || width > 128 || height > 128) return JNI_FALSE;
    const jsize byteCount = env->GetArrayLength(rgbaArray);
    const int64_t expected = static_cast<int64_t>(width) * static_cast<int64_t>(height) * 4;
    if (expected != byteCount) return JNI_FALSE;
    std::vector<jbyte> bytes(static_cast<size_t>(byteCount));
    env->GetByteArrayRegion(rgbaArray, 0, byteCount, bytes.data());
    if (env->ExceptionCheck()) { env->ExceptionClear(); return JNI_FALSE; }
    std::vector<uint8_t> pixels(static_cast<size_t>(byteCount));
    for (size_t i = 0; i < pixels.size(); ++i) pixels[i] = static_cast<uint8_t>(bytes[i]);
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    const auto found = std::find_if(g_sceneObjects.begin(), g_sceneObjects.end(), [objectId](const SceneObject& object) { return object.id == objectId; });
    if (found == g_sceneObjects.end()) return JNI_FALSE;
    found->textureWidth = width; found->textureHeight = height; found->textureRgba = std::make_shared<const std::vector<uint8_t>>(std::move(pixels));
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetObjectEmission(JNIEnv*, jobject, jint objectId,
        jfloat red, jfloat green, jfloat blue, jfloat intensity) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    const auto found = std::find_if(g_sceneObjects.begin(), g_sceneObjects.end(),
        [objectId](const SceneObject& object) { return object.id == objectId; });
    if (found == g_sceneObjects.end()) return;
    found->emissionColor = {
        std::clamp(static_cast<float>(red), 0.0f, 1.0f),
        std::clamp(static_cast<float>(green), 0.0f, 1.0f),
        std::clamp(static_cast<float>(blue), 0.0f, 1.0f)
    };
    found->emissionStrength = std::clamp(static_cast<float>(intensity), 0.0f, 4.0f);
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetPointLight(JNIEnv*, jobject,
        jfloat x, jfloat y, jfloat z, jfloat red, jfloat green, jfloat blue,
        jfloat intensity, jboolean enabled) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    g_pointLightX = std::clamp(static_cast<float>(x), -5.0f, 5.0f);
    g_pointLightY = std::clamp(static_cast<float>(y), -5.0f, 5.0f);
    g_pointLightZ = std::clamp(static_cast<float>(z), -5.0f, 5.0f);
    g_pointLightColor = {
        std::clamp(static_cast<float>(red), 0.0f, 1.0f),
        std::clamp(static_cast<float>(green), 0.0f, 1.0f),
        std::clamp(static_cast<float>(blue), 0.0f, 1.0f)
    };
    g_pointLightIntensity = std::clamp(static_cast<float>(intensity), 0.0f, 4.0f);
    g_pointLightEnabled = enabled == JNI_TRUE && g_pointLightIntensity > 0.0f;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetWater(JNIEnv*, jobject, jboolean enabled, jfloat level,
        jfloat seaState, jfloat tsunami, jfloat tsunamiCenter) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    g_waterEnabled = enabled == JNI_TRUE;
    const float value = static_cast<float>(level);
    g_waterLevel = std::isfinite(value) ? std::clamp(value, -5.0f, 5.0f) : -0.35f;
    const float sea = static_cast<float>(seaState);
    g_waterSea = std::isfinite(sea) ? std::clamp(sea, 0.0f, 1.0f) : 1.0f / 3.0f;
    const float surge = static_cast<float>(tsunami);
    g_waterTsunami = std::isfinite(surge) ? std::clamp(surge, 0.0f, 12.0f) : 0.0f;
    const float center = static_cast<float>(tsunamiCenter);
    g_waterCenter = std::isfinite(center) ? std::clamp(center, -400.0f, 400.0f) : -160.0f;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSpawnSplash(JNIEnv*, jobject, jfloat x, jfloat y, jfloat z,
        jfloat strength, jint count) {
    std::lock_guard<std::mutex> lock(g_particleMutex);
    static uint32_t seed = 1234567u;
    auto rnd = [&] { seed = seed * 1664525u + 1013904223u; return static_cast<float>(seed >> 8) / 16777216.0f; };
    const float s = std::clamp(static_cast<float>(strength), 0.0f, 1.5f);
    for (int i = 0; i < count; ++i) {
        if (g_particles.size() >= 1500) break;
        const float angle = rnd() * 6.2831853f;
        const float horiz = (0.4f + rnd() * 1.2f) * s;
        SplashParticle p{};
        p.x = static_cast<float>(x); p.y = static_cast<float>(y); p.z = static_cast<float>(z);
        p.vx = std::cos(angle) * horiz; p.vz = std::sin(angle) * horiz;
        p.vy = (1.5f + rnd() * 1.5f) * s;
        p.maxLife = 0.45f + 0.45f * rnd(); p.life = p.maxLife;
        p.size = 0.05f + 0.09f * s;
        g_particles.push_back(p);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetRaftInfluence(JNIEnv*, jobject, jfloat x, jfloat z,
        jfloat radius, jfloat strength) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    g_raftInfluence[0] = static_cast<float>(x);
    g_raftInfluence[1] = static_cast<float>(z);
    g_raftInfluence[2] = std::max(0.1f, static_cast<float>(radius));
    g_raftInfluence[3] = std::clamp(static_cast<float>(strength), 0.0f, 0.6f);
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetCameraMode(JNIEnv*, jobject, jboolean orthographic) {
    std::lock_guard<std::mutex> lock(g_cameraMutex);
    g_cameraOrtho = orthographic == JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeRemoveObject(JNIEnv*, jobject, jint objectId) {
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    const auto found = std::find_if(g_sceneObjects.begin(), g_sceneObjects.end(),
        [objectId](const SceneObject& object) { return object.id == objectId; });
    if (found == g_sceneObjects.end()) return;
    g_sceneObjects.erase(found);
    if (g_selectedObjectId == objectId) g_selectedObjectId = -1;
    g_selectedObjectIds.erase(std::remove(g_selectedObjectIds.begin(), g_selectedObjectIds.end(), objectId), g_selectedObjectIds.end());
    if (g_contactObjectId == objectId) g_contactObjectId = -1;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeSetObjectTransform(JNIEnv*,jobject,jint objectId,jfloat x,jfloat y,jfloat z,jfloat rotationX,jfloat rotationY,jfloat rotationZ,jfloat scale){
    std::lock_guard<std::mutex> lock(g_sceneMutex);
    const auto found=std::find_if(g_sceneObjects.begin(),g_sceneObjects.end(),[objectId](const SceneObject& object){return object.id==objectId;});
    if(found==g_sceneObjects.end())return;
    found->transform.x=std::clamp(static_cast<float>(x), -5.0f, 5.0f);
    found->transform.y=std::clamp(static_cast<float>(y), -5.0f, 5.0f);
    found->transform.z=std::clamp(static_cast<float>(z), -5.0f, 5.0f);
    auto wrap=[](float a){constexpr float tau=6.28318530718f;a=std::fmod(a,tau);return a<0?a+tau:a;};
    found->transform.rotationX=wrap(rotationX);found->transform.rotationY=wrap(rotationY);found->transform.rotationZ=wrap(rotationZ);
    found->transform.scale=std::clamp(static_cast<float>(scale), 0.10f, 4.0f);
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeGetStatus(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_statusMutex);
    return env->NewStringUTF(g_status.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeDestroySurface(JNIEnv*, jobject) {
    destroyRenderer(g_renderer);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ella_ai_NativeEngineBridge_nativeRuntimeInfo(JNIEnv* env, jobject) {
    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "ELLA ENGINE";
    app.pEngineName = "ELLA ENGINE";
    app.apiVersion = VK_API_VERSION_1_0;
    VkInstanceCreateInfo ci{};
    ci.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    ci.pApplicationInfo = &app;
    VkInstance instance = VK_NULL_HANDLE;
    const VkResult created = vkCreateInstance(&ci, nullptr, &instance);
    if (created != VK_SUCCESS) {
        const std::string json = "{\"engine\":\"ELLA ENGINE\",\"vulkan\":false,\"deviceCount\":0}";
        return env->NewStringUTF(json.c_str());
    }
    uint32_t count = 0;
    const VkResult enumerated = vkEnumeratePhysicalDevices(instance, &count, nullptr);
    std::ostringstream out;
    out << "{\"engine\":\"ELLA ENGINE\",\"vulkan\":"
        << (enumerated == VK_SUCCESS ? "true" : "false")
        << ",\"deviceCount\":" << (enumerated == VK_SUCCESS ? count : 0) << ",\"devices\":[";
    if (enumerated == VK_SUCCESS && count > 0) {
        std::vector<VkPhysicalDevice> devices(count);
        if (vkEnumeratePhysicalDevices(instance, &count, devices.data()) == VK_SUCCESS) {
            for (uint32_t i = 0; i < count; ++i) {
                VkPhysicalDeviceProperties props{};
                vkGetPhysicalDeviceProperties(devices[i], &props);
                if (i) out << ',';
                out << "{\"name\":\"" << props.deviceName << "\",\"apiVersion\":\""
                    << VK_VERSION_MAJOR(props.apiVersion) << '.'
                    << VK_VERSION_MINOR(props.apiVersion) << '.'
                    << VK_VERSION_PATCH(props.apiVersion) << "\"}";
            }
        }
    }
    out << "]}";
    vkDestroyInstance(instance, nullptr);
    const std::string json = out.str();
    return env->NewStringUTF(json.c_str());
}