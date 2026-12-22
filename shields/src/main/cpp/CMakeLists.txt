cmake_minimum_required(VERSION 3.22)
project(mdxshields C)

add_library(mdxshields SHARED shields.c)
# 16 KB page alignment (Android 15+). NDK 27 does not do this by default.
target_link_options(mdxshields PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384)
