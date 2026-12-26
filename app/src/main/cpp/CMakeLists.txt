cmake_minimum_required(VERSION 3.22.1)
project(ashen_engine LANGUAGES CXX)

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
