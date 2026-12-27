cmake_minimum_required(VERSION 3.22.1)
project(ella_engine LANGUAGES CXX)

add_library(ella_engine SHARED
    native_engine.cpp
)

target_compile_features(ella_engine PRIVATE cxx_std_20)
target_compile_options(ella_engine PRIVATE
    -Wall
    -Wextra
    -Wpedantic
    -Werror=return-type
)

find_library(android-lib android)
find_library(log-lib log)
find_library(vulkan-lib vulkan)

target_link_libraries(ella_engine PRIVATE
    ${android-lib}
    ${log-lib}
    ${vulkan-lib}
)
