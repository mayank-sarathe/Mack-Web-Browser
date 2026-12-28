#!/bin/sh
# Builds brave/adblock-rust (via shields/rust) as static libs for the Android ABIs, then Gradle links them
# into libmdxshields.so (16 KB aligned). Needs rustup, the android targets and cargo-ndk.
set -e
cd "$(dirname "$0")/../shields/rust"
. "$HOME/.cargo/env"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$HOME/Android/Sdk/ndk/27.2.12479018}"
cargo ndk --platform 30 -t arm64-v8a -t x86_64 build --release --locked
for p in "arm64-v8a aarch64-linux-android" "x86_64 x86_64-linux-android"; do
  set -- $p
  mkdir -p "../src/main/rustlibs/$1"
  cp "target/$2/release/libmdxshields_rs.a" "../src/main/rustlibs/$1/"
done
