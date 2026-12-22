cmake_minimum_required(VERSION 3.22)
project(mdxshields C)

# brave/adblock-rust wrapper, built by tools/build-rust.sh (cargo-ndk) into src/main/rustlibs/<abi>.
add_library(mdxshields_rs STATIC IMPORTED)
set_target_properties(mdxshields_rs PROPERTIES IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/../rustlibs/${ANDROID_ABI}/libmdxshields_rs.a)

add_library(mdxshields SHARED shields.c)
target_link_libraries(mdxshields mdxshields_rs dl m log)
# 16 KB page alignment (Android 15+). NDK 27 does not do this by default.
target_link_options(mdxshields PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,--gc-sections -Wl,--exclude-libs,ALL)
