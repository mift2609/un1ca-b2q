# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
cmake_minimum_required(VERSION 3.28)
project(unica_mosey)
set(CMAKE_CXX_STANDARD 23)

# Vendored sources (see ../vendor/PROVENANCE.txt).
set(VENDOR ${CMAKE_CURRENT_SOURCE_DIR}/../vendor)
set(XDL ${VENDOR}/xDL/xdl/src/main/cpp)

# LSPlant as a static library; standalone mode links the prefab libcxx statically.
set(LSPLANT_STANDALONE ON)
set(LSPLANT_BUILD_SHARED OFF CACHE BOOL "" FORCE)
add_subdirectory(${VENDOR}/lsplant/lsplant/src/main/jni lsplant)

# Dobby: vendored prebuilt static library (see ../vendor/PROVENANCE.txt).
add_library(dobby_vendored STATIC IMPORTED)
set_target_properties(dobby_vendored PROPERTIES
        IMPORTED_LOCATION ${VENDOR}/dobby/lib/${ANDROID_ABI}/libdobby.a
        INTERFACE_INCLUDE_DIRECTORIES ${VENDOR}/dobby/include)

add_library(unica_mosey SHARED
        mosey_hook.cpp
        xdl_prefix.c
        ${XDL}/xdl_iterate.c
        ${XDL}/xdl_linker.c
        ${XDL}/xdl_lzma.c
        ${XDL}/xdl_util.c)
target_include_directories(unica_mosey PRIVATE . ${XDL}/include ${XDL})
set_target_properties(unica_mosey PROPERTIES CXX_SCAN_FOR_MODULES ON)
target_compile_options(unica_mosey PRIVATE -fvisibility=hidden -Wno-gnu-string-literal-operator-template)
target_link_options(unica_mosey PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
target_link_libraries(unica_mosey PRIVATE lsplant_static dobby_vendored log)
