# Only the four transport/diagnostic translation units below are used. No
# upstream image converters, JPEG library, generated controls or examples.
include(FetchContent)
set(uvc_revision b1d1516f63dc0a77998553567c26ee4e613e23f4)
FetchContent_Declare(indigo_libuvc
    URL https://codeload.github.com/libuvc/libuvc/tar.gz/${uvc_revision}
    URL_HASH SHA256=78449c5f671dc27dd343a5d49fb8bf976f53ebdfb3dce875dd5e68c0ac645f55
    TLS_VERIFY TRUE)
FetchContent_GetProperties(indigo_libuvc)
if(NOT indigo_libuvc_POPULATED)
    FetchContent_Populate(indigo_libuvc)
endif()
set(uvc "${indigo_libuvc_SOURCE_DIR}")
set(libuvc_VERSION 0.0.10)
set(libuvc_VERSION_MAJOR 0)
set(libuvc_VERSION_MINOR 0)
set(libuvc_VERSION_PATCH 10)
configure_file("${uvc}/include/libuvc/libuvc_config.h.in" libuvc/libuvc_config.h)

add_library(indigo_uvc_jni SHARED
    uvc_jni.cpp uvc_transport.cpp uvc_controls.cpp uvc_settings.cpp
    ${uvc}/src/device.c ${uvc}/src/stream.c ${uvc}/src/init.c ${uvc}/src/diag.c)
target_include_directories(indigo_uvc_jni PRIVATE
    ${CMAKE_CURRENT_BINARY_DIR} ${uvc}/include ${CMAKE_SOURCE_DIR}/qhyccd/libusb-1.0)
target_compile_features(indigo_uvc_jni PRIVATE cxx_std_17)
target_compile_definitions(indigo_uvc_jni PRIVATE
    LIBUVC_NUM_TRANSFER_BUFS=16 LIBUVC_PACKETS_PER_TRANSFER_MAX=8)
target_compile_options(indigo_uvc_jni PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections)
set(exports "${CMAKE_CURRENT_SOURCE_DIR}/exports.map")
target_link_options(indigo_uvc_jni PRIVATE
    -Wl,--version-script=${exports} -Wl,--exclude-libs,ALL -Wl,--gc-sections
    -Wl,--wrap=libusb_init -Wl,--wrap=libusb_control_transfer -Wl,-z,max-page-size=16384)
set_property(TARGET indigo_uvc_jni APPEND PROPERTY LINK_DEPENDS "${exports}")

# The standalone Rust crate has no native dependencies. The NDK links its
# static archive here, so no additional Java load names or JNI source sets.
set(rust "${CMAKE_CURRENT_SOURCE_DIR}/../../rust/uvc_diagnostic")
set(archive "${CMAKE_CURRENT_BINARY_DIR}/rust/aarch64-linux-android/release/libuvc_diagnostic.a")
add_custom_command(OUTPUT "${archive}"
    COMMAND cargo build --release --locked --offline --target aarch64-linux-android
            --target-dir "${CMAKE_CURRENT_BINARY_DIR}/rust"
    WORKING_DIRECTORY "${rust}"
    DEPENDS "${rust}/Cargo.toml" "${rust}/Cargo.lock" "${rust}/src/lib.rs" "${rust}/src/controls.rs"
            "${rust}/src/burst.rs" "${rust}/src/guide.rs"
    VERBATIM)
add_custom_target(uvc_diagnostic_rust DEPENDS "${archive}")
add_dependencies(indigo_uvc_jni uvc_diagnostic_rust)
target_link_libraries(indigo_uvc_jni PRIVATE "${archive}"
    ${CMAKE_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libusb1.0.so log dl)
