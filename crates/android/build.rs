//! With RAR on Android the C++ runtime is linked statically, and an empty libpthread.a stands in for UnRAR's pthread link.

use std::path::PathBuf;

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-env-changed=ANDROID_NDK_HOME");
    let android = std::env::var("CARGO_CFG_TARGET_OS").is_ok_and(|os| os == "android");
    if !android || std::env::var_os("CARGO_FEATURE_RAR").is_none() {
        return;
    }
    let out = PathBuf::from(std::env::var_os("OUT_DIR").expect("cargo sets OUT_DIR"));
    // An ar archive with no members is just its magic line.
    std::fs::write(out.join("libpthread.a"), b"!<arch>\n").expect("writing libpthread.a");
    println!("cargo:rustc-link-search=native={}", out.display());

    let ndk = std::env::var_os("ANDROID_NDK_HOME")
        .or_else(|| std::env::var_os("ANDROID_NDK_ROOT"))
        .map(PathBuf::from)
        .expect("ANDROID_NDK_HOME names the NDK; cargo-ndk sets it");
    let prebuilt = ndk.join("toolchains/llvm/prebuilt");
    let host = std::fs::read_dir(&prebuilt)
        .ok()
        .and_then(|mut d| d.next())
        .and_then(|e| e.ok())
        .map(|e| e.path())
        .unwrap_or_else(|| panic!("no prebuilt toolchain in {}", prebuilt.display()));
    let target = std::env::var("TARGET").expect("cargo sets TARGET");
    // The sysroot names 32-bit ARM by its ABI rather than Rust's triple.
    let triple = target.replace("armv7-linux-androideabi", "arm-linux-androideabi");
    let lib = host.join("sysroot/usr/lib").join(&triple);
    // Only the runtime is copied: the sysroot folder would make the linker pick its static libc.a over libc.so.
    for name in ["libc++_static.a", "libc++abi.a"] {
        std::fs::copy(lib.join(name), out.join(name))
            .unwrap_or_else(|e| panic!("copying {} from {}: {e}", name, lib.display()));
    }
    println!("cargo:rustc-link-lib=static=c++_static");
    println!("cargo:rustc-link-lib=static=c++abi");
}
