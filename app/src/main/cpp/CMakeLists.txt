cmake_minimum_required(VERSION 3.22.1)
project(ashen_engine LANGUAGES CXX)

if(ANDROID)
    add_library(ashen_engine SHARED
        native_engine.cpp
    )

    target_compile_features(ashen_engine PRIVATE cxx_std_20)
    target_compile_options(ashen_engine PRIVATE
        -Wall
        -Wextra
        -Wpedantic
        -Werror=return-type
    )

    find_library(android-lib android)
    find_library(log-lib log)
    find_library(vulkan-lib vulkan)

    target_link_libraries(ashen_engine PRIVATE
        ${android-lib}
        ${log-lib}
        ${vulkan-lib}
    )
endif()

# Host tests validate the reusable mesh data model without Android/Vulkan headers.
include(CTest)
if(BUILD_TESTING AND NOT ANDROID)
    add_executable(ashen_mesh_data_tests mesh_data_tests.cpp)
    target_compile_features(ashen_mesh_data_tests PRIVATE cxx_std_20)
    target_compile_options(ashen_mesh_data_tests PRIVATE -Wall -Wextra -Wpedantic -Werror=return-type)
    add_test(NAME ashen_mesh_data_tests COMMAND ashen_mesh_data_tests)
endif()
