//! Windows application icon and `VERSIONINFO` resource embedding.

use std::io::Write;
use std::process;

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed=../../../assets/app-icon/guitarcraft.ico");
    println!("cargo:rerun-if-env-changed=GUITARCRAFT_REQUIRE_WINRES");

    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("windows") {
        return;
    }

    let mut res = winresource::WindowsResource::new();
    res.set_icon("../../../assets/app-icon/guitarcraft.ico")
        .set("ProductName", "GuitarCraft")
        .set("FileDescription", "GuitarCraft — guitar tablature and score editor")
        .set("CompanyName", "GuitarCraft")
        .set("LegalCopyright", "Copyright (c) the GuitarCraft authors. MIT OR Apache-2.0.")
        .set("OriginalFilename", "guitarcraft.exe")
        .set("InternalName", "guitarcraft");

    if let Err(e) = res.compile() {
        if std::env::var_os("GUITARCRAFT_REQUIRE_WINRES").is_some() {
            let _ = writeln!(std::io::stderr(), "failed to compile Windows resources: {e}");
            process::exit(1);
        }
        println!("cargo:warning=guitarcraft.exe built without icon/version resources: {e}");
    }
}
