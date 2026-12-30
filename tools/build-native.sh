#!/bin/zsh
# Builds the ad blocker for the TV (32-bit ARM). Needs Rust, its Android target, and the NDK.
set -e
cd "${0:A:h}/.."
: ${ANDROID_HOME:=/opt/homebrew/share/android-commandlinetools}
export PATH="$HOME/.cargo/bin:$PATH"
ndk=$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1)
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin/armv7a-linux-androideabi30-clang"
# Replaces flags from the user's own Cargo settings, which may be for the Mac's processor.
# The remapping keeps the folders of this Mac, and so the user's name, out of the app.
export RUSTFLAGS="-C target-feature=+neon --remap-path-prefix=$HOME=/build"
cargo build --quiet --manifest-path native/Cargo.toml --release --lib --target armv7-linux-androideabi
out=app/src/main/jniLibs/armeabi-v7a
mkdir -p $out
cp native/target/armv7-linux-androideabi/release/libsalon_blocker.so $out/
