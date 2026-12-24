#include <jni.h>
#include <android/native_window_jni.h>

// Enable the Android WSI declarations before Vulkan headers are included.
#ifndef VK_USE_PLATFORM_ANDROID_KHR
#define VK_USE_PLATFORM_ANDROID_KHR 1
#endif
#include <vulkan/vulkan.h>

#include <algorithm>
#include <cstdint>
#include <sstream>
#include <string>
#include <vector>

namespace {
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
    std::vector<VkImageView> views;
    std::vector<VkFramebuffer> framebuffers;
    VkCommandPool commandPool = VK_NULL_HANDLE;
    std::vector<VkCommandBuffer> commands;
    VkSemaphore acquired = VK_NULL_HANDLE;
    VkSemaphore rendered = VK_NULL_HANDLE;
    VkFence fence = VK_NULL_HANDLE;
};

bool ok(VkResult r) { return r == VK_SUCCESS; }
Renderer g_renderer;

void destroySwapchain(Renderer& r) {
    if (r.device == VK_NULL_HANDLE) return;
    if (r.fence) vkDeviceWaitIdle(r.device);
    for (auto fb : r.framebuffers) vkDestroyFramebuffer(r.device, fb, nullptr);
    r.framebuffers.clear();
    for (auto view : r.views) vkDestroyImageView(r.device, view, nullptr);
    r.views.clear();
    if (r.renderPass) vkDestroyRenderPass(r.device, r.renderPass, nullptr);
    r.renderPass = VK_NULL_HANDLE;
    if (r.commandPool) vkDestroyCommandPool(r.device, r.commandPool, nullptr);
    r.commandPool = VK_NULL_HANDLE;
    r.commands.clear();
    if (r.swapchain) vkDestroySwapchainKHR(r.device, r.swapchain, nullptr);
    r.swapchain = VK_NULL_HANDLE;
    if (r.acquired) vkDestroySemaphore(r.device, r.acquired, nullptr);
    if (r.rendered) vkDestroySemaphore(r.device, r.rendered, nullptr);
    if (r.fence) vkDestroyFence(r.device, r.fence, nullptr);
    r.acquired = r.rendered = VK_NULL_HANDLE;
    r.fence = VK_NULL_HANDLE;
}

bool createSwapchain(Renderer& r) {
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
    if (!ok(vkCreateSwapchainKHR(r.device, &ci, nullptr, &r.swapchain))) return false;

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

    VkAttachmentDescription attachment{};
    attachment.format = r.format; attachment.samples = VK_SAMPLE_COUNT_1_BIT;
    attachment.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR; attachment.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    attachment.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    attachment.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    attachment.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    attachment.finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    VkAttachmentReference ref{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription subpass{}; subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount = 1; subpass.pColorAttachments = &ref;
    VkRenderPassCreateInfo rp{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    rp.attachmentCount = 1; rp.pAttachments = &attachment; rp.subpassCount = 1; rp.pSubpasses = &subpass;
    if (!ok(vkCreateRenderPass(r.device, &rp, nullptr, &r.renderPass))) return false;

    for (auto view : r.views) {
        VkFramebufferCreateInfo fi{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
        fi.renderPass = r.renderPass; fi.attachmentCount = 1; fi.pAttachments = &view;
        fi.width = r.extent.width; fi.height = r.extent.height; fi.layers = 1;
        VkFramebuffer fb = VK_NULL_HANDLE;
        if (!ok(vkCreateFramebuffer(r.device, &fi, nullptr, &fb))) return false;
        r.framebuffers.push_back(fb);
    }
    VkCommandPoolCreateInfo pi{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
    pi.queueFamilyIndex = r.queueFamily; pi.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    if (!ok(vkCreateCommandPool(r.device, &pi, nullptr, &r.commandPool))) return false;
    r.commands.resize(count);
    VkCommandBufferAllocateInfo ai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    ai.commandPool = r.commandPool; ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY; ai.commandBufferCount = count;
    if (!ok(vkAllocateCommandBuffers(r.device, &ai, r.commands.data()))) return false;
    VkSemaphoreCreateInfo si{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    if (!ok(vkCreateSemaphore(r.device, &si, nullptr, &r.acquired)) ||
        !ok(vkCreateSemaphore(r.device, &si, nullptr, &r.rendered))) return false;
    VkFenceCreateInfo fence{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO}; fence.flags = VK_FENCE_CREATE_SIGNALED_BIT;
    if (!ok(vkCreateFence(r.device, &fence, nullptr, &r.fence))) return false;
    return true;
}

bool createRenderer(Renderer& r, ANativeWindow* window) {
    r.window = window;
    const char* extensions[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.pApplicationName = "ASHEN ENGINE Studio"; app.apiVersion = VK_API_VERSION_1_0;
    VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    ici.pApplicationInfo = &app; ici.enabledExtensionCount = 2; ici.ppEnabledExtensionNames = extensions;
    if (!ok(vkCreateInstance(&ici, nullptr, &r.instance))) return false;
    VkAndroidSurfaceCreateInfoKHR sci{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
    sci.window = window;
    if (!ok(vkCreateAndroidSurfaceKHR(r.instance, &sci, nullptr, &r.surface))) return false;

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
    if (!r.physical) return false;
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
    if (!ok(vkCreateDevice(r.physical, &dci, nullptr, &r.device))) return false;
    vkGetDeviceQueue(r.device, r.queueFamily, 0, &r.queue);
    return createSwapchain(r);
}

bool recreateSwapchain(Renderer& r) {
    if (!r.device) return false;
    if (!ok(vkDeviceWaitIdle(r.device))) return false;
    destroySwapchain(r);
    return createSwapchain(r);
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
Java_com_ashen_ai_NativeEngineBridge_nativeCreateSurface(JNIEnv* env, jobject, jobject surface) {
    auto* window = ANativeWindow_fromSurface(env, surface);
    if (!window) return JNI_FALSE;
    destroyRenderer(g_renderer);
    return createRenderer(g_renderer, window) ? JNI_TRUE : (destroyRenderer(g_renderer), JNI_FALSE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ashen_ai_NativeEngineBridge_nativeRenderFrame(JNIEnv*, jobject) {
    Renderer& renderer = g_renderer;
    if (!renderer.device || renderer.commands.empty()) return JNI_FALSE;
    if (!ok(vkWaitForFences(renderer.device, 1, &renderer.fence, VK_TRUE, 100000000ULL))) return JNI_FALSE;
    uint32_t index = 0;
    VkResult acquire = vkAcquireNextImageKHR(renderer.device, renderer.swapchain, 100000000ULL, renderer.acquired, VK_NULL_HANDLE, &index);
    if (acquire == VK_ERROR_OUT_OF_DATE_KHR) {
        return recreateSwapchain(renderer) ? JNI_FALSE : JNI_FALSE;
    }
    if (acquire != VK_SUCCESS && acquire != VK_SUBOPTIMAL_KHR) return JNI_FALSE;
    vkResetFences(renderer.device, 1, &renderer.fence);
    VkCommandBuffer cmd = renderer.commands[index];
    vkResetCommandBuffer(cmd, 0);
    VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    vkBeginCommandBuffer(cmd, &begin);
    VkClearValue clear{}; clear.color = {{0.035f, 0.045f, 0.065f, 1.0f}};
    VkRenderPassBeginInfo pass{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
    pass.renderPass = renderer.renderPass; pass.framebuffer = renderer.framebuffers[index];
    pass.renderArea.extent = renderer.extent; pass.clearValueCount = 1; pass.pClearValues = &clear;
    vkCmdBeginRenderPass(cmd, &pass, VK_SUBPASS_CONTENTS_INLINE);
    vkCmdEndRenderPass(cmd);
    if (!ok(vkEndCommandBuffer(cmd))) return VK_FALSE;
    const VkPipelineStageFlags stage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    submit.waitSemaphoreCount = 1; submit.pWaitSemaphores = &renderer.acquired;
    submit.pWaitDstStageMask = &stage; submit.commandBufferCount = 1; submit.pCommandBuffers = &cmd;
    submit.signalSemaphoreCount = 1; submit.pSignalSemaphores = &renderer.rendered;
    if (!ok(vkQueueSubmit(renderer.queue, 1, &submit, renderer.fence))) return VK_FALSE;
    VkPresentInfoKHR present{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    present.waitSemaphoreCount = 1; present.pWaitSemaphores = &renderer.rendered;
    present.swapchainCount = 1; present.pSwapchains = &renderer.swapchain; present.pImageIndices = &index;
    const VkResult result = vkQueuePresentKHR(renderer.queue, &present);
    if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR || acquire == VK_SUBOPTIMAL_KHR) {
        recreateSwapchain(renderer);
        return JNI_FALSE;
    }
    return result == VK_SUCCESS ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ashen_ai_NativeEngineBridge_nativeDestroySurface(JNIEnv*, jobject) {
    destroyRenderer(g_renderer);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ashen_ai_NativeEngineBridge_nativeRuntimeInfo(JNIEnv* env, jobject) {
    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "ASHEN ENGINE";
    app.pEngineName = "ASHEN ENGINE";
    app.apiVersion = VK_API_VERSION_1_0;
    VkInstanceCreateInfo ci{};
    ci.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    ci.pApplicationInfo = &app;
    VkInstance instance = VK_NULL_HANDLE;
    const VkResult created = vkCreateInstance(&ci, nullptr, &instance);
    if (created != VK_SUCCESS) {
        const std::string json = "{\"engine\":\"ASHEN ENGINE\",\"vulkan\":false,\"deviceCount\":0}";
        return env->NewStringUTF(json.c_str());
    }
    uint32_t count = 0;
    const VkResult enumerated = vkEnumeratePhysicalDevices(instance, &count, nullptr);
    std::ostringstream out;
    out << "{\"engine\":\"ASHEN ENGINE\",\"vulkan\":"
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
