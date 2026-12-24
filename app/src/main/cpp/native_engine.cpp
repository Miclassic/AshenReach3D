#include <jni.h>
#include <vulkan/vulkan.h>

#include <sstream>
#include <string>
#include <vector>

namespace {

std::string jsonEscape(const char* value) {
    std::string result;
    if (value == nullptr) return result;

    for (const unsigned char ch : std::string(value)) {
        switch (ch) {
            case '\\': result += "\\\\"; break;
            case '"': result += "\\\""; break;
            case '\n': result += "\\n"; break;
            case '\r': result += "\\r"; break;
            case '\t': result += "\\t"; break;
            default:
                if (ch >= 0x20) result += static_cast<char>(ch);
                break;
        }
    }
    return result;
}

std::string inspectVulkan() {
    VkApplicationInfo applicationInfo{};
    applicationInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    applicationInfo.pApplicationName = "ASHEN ENGINE";
    applicationInfo.applicationVersion = VK_MAKE_VERSION(0, 1, 0);
    applicationInfo.pEngineName = "ASHEN ENGINE";
    applicationInfo.engineVersion = VK_MAKE_VERSION(0, 1, 0);
    // Request Vulkan 1.0 for the widest Android device compatibility.
    applicationInfo.apiVersion = VK_API_VERSION_1_0;

    VkInstanceCreateInfo createInfo{};
    createInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    createInfo.pApplicationInfo = &applicationInfo;

    VkInstance instance = VK_NULL_HANDLE;
    const VkResult createResult = vkCreateInstance(&createInfo, nullptr, &instance);
    if (createResult != VK_SUCCESS) {
        std::ostringstream error;
        error << "{\"engine\":\"ASHEN ENGINE\",\"vulkan\":false,\"stage\":\"instance\",\"vkResult\":"
              << static_cast<int>(createResult) << "}";
        return error.str();
    }

    uint32_t deviceCount = 0;
    VkResult enumerateResult = vkEnumeratePhysicalDevices(instance, &deviceCount, nullptr);
    if (enumerateResult != VK_SUCCESS) {
        vkDestroyInstance(instance, nullptr);
        return "{\"engine\":\"ASHEN ENGINE\",\"vulkan\":true,\"devices\":[],\"warning\":\"device enumeration failed\"}";
    }

    std::vector<VkPhysicalDevice> devices(deviceCount);
    if (deviceCount > 0) {
        enumerateResult = vkEnumeratePhysicalDevices(instance, &deviceCount, devices.data());
    }

    std::ostringstream output;
    output << "{\"engine\":\"ASHEN ENGINE\",\"engineVersion\":\"0.1.0-native-bootstrap\","
           << "\"vulkan\":true,\"deviceCount\":" << deviceCount << ",\"devices\":[";
    const uint32_t safeCount = enumerateResult == VK_SUCCESS ? deviceCount : 0;
    for (uint32_t index = 0; index < safeCount; ++index) {
        VkPhysicalDeviceProperties properties{};
        vkGetPhysicalDeviceProperties(devices[index], &properties);
        if (index > 0) output << ',';
        output << "{\"name\":\"" << jsonEscape(properties.deviceName)
               << "\",\"apiVersion\":\"" << VK_VERSION_MAJOR(properties.apiVersion)
               << '.' << VK_VERSION_MINOR(properties.apiVersion) << '.' << VK_VERSION_PATCH(properties.apiVersion)
               << "\",\"maxImageDimension2D\":" << properties.limits.maxImageDimension2D
               << ",\"type\":" << static_cast<int>(properties.deviceType) << '}';
    }
    output << "]}";

    vkDestroyInstance(instance, nullptr);
    return output.str();
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_ashen_ai_NativeEngineBridge_nativeRuntimeInfo(JNIEnv* env, jobject /* thiz */) {
    const std::string info = inspectVulkan();
    return env->NewStringUTF(info.c_str());
}
