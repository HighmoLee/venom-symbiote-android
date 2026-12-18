cmake_minimum_required(VERSION 3.22.1)
project(venom_symbiote CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

get_filename_component(VENOM_PROJECT_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
set(VENOM_DIR "${VENOM_PROJECT_ROOT}/third_party/venom")

file(GLOB VENOM_SOURCES CONFIGURE_DEPENDS "${VENOM_DIR}/*.cpp")

add_library(venom SHARED
    venom_bridge.cpp
    venom_jni.cpp
    ${VENOM_SOURCES}
)

target_include_directories(venom PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/shim"
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${VENOM_DIR}"
)

target_compile_options(venom PRIVATE
    -O2
    -ffile-prefix-map=${VENOM_PROJECT_ROOT}=.
    -fmacro-prefix-map=${VENOM_PROJECT_ROOT}=.
    -Wno-unused-variable
    -Wno-unused-parameter
    -Wno-sign-compare
    -Wno-format-security
)

target_link_libraries(venom PRIVATE
    android
    log
    jnigraphics
)
