cmake_minimum_required(VERSION 3.22.1)
project(AdbSshTunnel)
include(${CMAKE_CURRENT_LIST_DIR}/../vendor/native.cmake)
option(BUILD_ROOT_CONTROLLER "Build the optional root ADB controller" OFF)
# Keep the upstream cryptographic implementations; optimize release hot paths
# for throughput without CPU-specific instructions or relaxed arithmetic.
foreach(target tomcrypt tommath dropbear)
    target_compile_options(${target} PRIVATE "$<$<NOT:$<CONFIG:Debug>>:-O3>")
endforeach()
target_sources(dropbear PRIVATE src/main/cpp/tunnel-physical.c)
target_include_directories(dropbear PRIVATE ${CMAKE_CURRENT_LIST_DIR}/../tools)
# Both the daemon and the JNI wrapper consume the same Dropbear archive.
set_property(TARGET dropbear APPEND PROPERTY INTERFACE_LINK_LIBRARIES android)
target_sources(jni-dropbear PRIVATE src/main/cpp/hostkey-jni.c)
# The original Java API is now a lazy wrapper; keep upstream source pinned and unchanged.
target_compile_definitions(jni-dropbear PRIVATE
    Java_com_hardbacknutter_sshd_SshdService_getDropbearVersion=Java_com_hardbacknutter_sshd_SshdService_loadedDropbearVersion)
add_executable(tunnel-server src/main/cpp/tunnel-server.c)
target_include_directories(tunnel-server PRIVATE ${DROPBEAR_INCLUDES}
    ${CMAKE_CURRENT_LIST_DIR}/../vendor/Sshd4a/app/src/main/cpp)
target_link_libraries(tunnel-server tommath tomcrypt dropbear z)
target_link_options(tunnel-server PRIVATE -Wl,-z,max-page-size=16384)
if(NOT DEFINED TUNNEL_JNI_DIR)
    message(FATAL_ERROR "TUNNEL_JNI_DIR must identify the distribution's native directory")
endif()
add_custom_command(TARGET tunnel-server POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E make_directory "${TUNNEL_JNI_DIR}/${ANDROID_ABI}"
    COMMAND ${CMAKE_COMMAND} -E copy "$<TARGET_FILE:tunnel-server>"
        "${TUNNEL_JNI_DIR}/${ANDROID_ABI}/libtunnel-server.so")
if(BUILD_ROOT_CONTROLLER)
    add_executable(root-controller src/main/cpp/root-controller.c)
    target_compile_options(root-controller PRIVATE -Wall -Wextra -Werror)
    target_link_options(root-controller PRIVATE -Wl,-z,max-page-size=16384)
    if(NOT DEFINED ROOT_CONTROLLER_ASSETS_DIR)
        message(FATAL_ERROR "ROOT_CONTROLLER_ASSETS_DIR must identify the distribution's assets directory")
    endif()
    set(CONTROLLER_ASSETS "${ROOT_CONTROLLER_ASSETS_DIR}/${ANDROID_ABI}")
    add_custom_command(TARGET root-controller POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E make_directory "${CONTROLLER_ASSETS}"
        COMMAND ${CMAKE_COMMAND} -E copy "$<TARGET_FILE:root-controller>" "${CONTROLLER_ASSETS}/root-controller")
    add_dependencies(jni-dropbear root-controller)
endif()
