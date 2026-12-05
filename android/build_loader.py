"""Build the standalone ARM64 launcher with a user-supplied signing key."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "android/app"
PUBLIC = ROOT / "android/public-loader"
NAMESPACE = "http://schemas.android.com/apk/res/android"
JAVA_PACKAGE = "local.retroid.shadowhearts"
PACKAGE = "io.github.dawoodtogoo2020.shadowhearts"
RUNTIME_HASHES = {
    "libwgpu_native.so": "8fa49645ac72c470c4bc386b3f28ad48df3d2d56cd67c01e259361c30d91614b",
    "libc++_shared.so": "7466ed097631a564ed6bff0b47768caa76bf03270d2047b5a65c03f497b824df",
}


def run(*args):
    subprocess.run([str(a) for a in args], check=True)


def build(args, stage):
    libraries = {p.name: p for p in (args.wgpu, args.libcxx)}
    if libraries.keys() != RUNTIME_HASHES.keys():
        raise ValueError("Supply the original wgpu-native and Android libc++ library filenames.")
    for name, lib in libraries.items():
        if hashlib.sha256(lib.read_bytes()).hexdigest() != RUNTIME_HASHES[name]:
            raise ValueError(f"Unrecognized dependency: {name}")
    ET.register_namespace("android", NAMESPACE)
    manifest = ET.parse(APP / "AndroidManifest.xml")
    root = manifest.getroot()
    attr = lambda name: "{" + NAMESPACE + "}" + name
    root.set("package", PACKAGE)
    root.set(attr("versionName"), "0.2.0")
    root.set(attr("versionCode"), "2")
    for activity in root.findall("application/activity"):
        name = activity.get(attr("name"))
        if name.startswith("."):
            activity.set(attr("name"), JAVA_PACKAGE + name)
        if name == ".GameActivity":
            activity.set(attr("exported"), "false")
    manifest.write(stage / "AndroidManifest.xml", encoding="utf-8", xml_declaration=True)
    res = stage / "res"
    shutil.copytree(APP / "res", res)
    shutil.copyfile(PUBLIC / "background.webp", res / "drawable-nodpi/launcher_train.webp")
    (res / "values/build_variant.xml").write_text(
        '<resources><bool name="import_owner_module">true</bool></resources>', encoding="utf-8")
    for folder in ("gen", "classes", "dex"):
        (stage / folder).mkdir()
    suffix = ".exe" if os.name == "nt" else ""
    java = Path(os.environ["JAVA_HOME"]) / "bin"
    bt = args.build_tools
    platform = args.android_jar
    signing = bt / "lib/apksigner.jar"
    aapt = bt / ("aapt2" + suffix)
    align = bt / ("zipalign" + suffix)
    apk = stage / "launcher.apk"
    run(aapt, "compile", "--dir", res, "-o", stage / "resources.zip")
    run(aapt, "link", "-o", apk, "-I", platform, "--manifest", stage / "AndroidManifest.xml",
        "--java", stage / "gen", "--custom-package", JAVA_PACKAGE, "--min-sdk-version", "29",
        "--target-sdk-version", "35", stage / "resources.zip")
    sources = sorted((APP / "src").rglob("*.java")) + sorted((stage / "gen").rglob("*.java"))
    run(java / ("javac" + suffix), "--release", "11", "-encoding", "UTF-8", "-classpath", platform,
        "-d", stage / "classes", *sources)
    run(java / ("jar" + suffix), "--create", "--file", stage / "classes.jar", "-C", stage / "classes", ".")
    jvm = java / ("java" + suffix)
    run(jvm, "-cp", bt / "lib/d8.jar", "com.android.tools.r8.D8", "--min-api", "29",
        "--lib", platform, "--output", stage / "dex", stage / "classes.jar")
    with ZipFile(apk, "a") as archive:
        archive.write(stage / "dex/classes.dex", "classes.dex", compress_type=ZIP_DEFLATED)
        archive.write(PUBLIC / "THIRD-PARTY-NOTICES.txt", "assets/THIRD-PARTY-NOTICES.txt", compress_type=ZIP_DEFLATED)
        for name, lib in libraries.items():
            archive.write(lib, f"lib/arm64-v8a/{name}", compress_type=ZIP_STORED)
    run(align, "-f", "-P", "16", "4", apk, stage / "aligned.apk")
    signed = stage / "signed.apk"
    run(jvm, "-jar", signing, "sign", "--ks", args.keystore, "--ks-key-alias", args.alias,
        "--ks-pass", "env:SHADOW_SIGNING_PASSWORD", "--key-pass", "env:SHADOW_SIGNING_PASSWORD",
        "--v4-signing-enabled", "false", "--out", signed, stage / "aligned.apk")
    run(jvm, "-jar", signing, "verify", "--verbose", signed)
    run(align, "-c", "-P", "16", "4", signed)
    with ZipFile(signed) as archive:
        native = {n for n in archive.namelist() if n.startswith("lib/")}
        if native != {f"lib/arm64-v8a/{n}" for n in libraries} or archive.testzip() is not None:
            raise ValueError("Signed APK contents differ from the expected launcher.")
    os.replace(signed, args.output)
    print(args.output.name, hashlib.sha256(args.output.read_bytes()).hexdigest())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("build-tools", "android-jar", "wgpu", "libcxx", "keystore", "output"):
        parser.add_argument("--" + flag, type=Path, required=True)
    parser.add_argument("--alias", required=True)
    options = parser.parse_args()
    if not os.environ.get("SHADOW_SIGNING_PASSWORD") or not os.environ.get("JAVA_HOME"):
        parser.error("Set JAVA_HOME and SHADOW_SIGNING_PASSWORD.")
    options.output = options.output.resolve()
    options.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="build-launcher-", dir=options.output.parent) as temp:
        build(options, Path(temp))
