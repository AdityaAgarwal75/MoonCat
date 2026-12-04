#!/usr/bin/env python3
"""Rebuild the standalone Mobile v15 playback preview from its exact input APK."""
import argparse
import hashlib
import io
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile

from PIL import Image

ROOT = Path(__file__).resolve().parent
BASE_SHA256 = "f1ee504978aeedd05902be560dad802cfc51cf3545966de5bb4f2059720ef37f"
TEST_ID = "dev.mooncat.mobile.v3.testing"
ACTIVITY = "dev.mooncat.mobile.RaceActivity"


def run(*args):
    subprocess.run(args, check=True)


def rename_manifest(data):
    replacements = {
        "dev.mooncat.mobile.MainActivity": ACTIVITY,
        "dev.mooncat.mobile.v3.preview": TEST_ID,
        "15.0.0-preview.1": "15.0.0-preview.2",
    }
    for original, replacement in replacements.items():
        assert len(original) == len(replacement), "Binary string-pool entries must retain their lengths"
        changed = False
        for encoding in ("utf-8", "utf-16-le"):
            old_bytes = original.encode(encoding)
            if old_bytes in data:
                data = data.replace(old_bytes, replacement.encode(encoding))
                changed = True
        if not changed:
            raise ValueError(f"Expected input manifest string missing: {original}")
    return data


def package(source, destination, dex):
    with ZipFile(source) as original, ZipFile(destination, "w") as rebuilt:
        with Image.open(ROOT / "brand.png") as brand:
            for entry in original.infolist():
                name = entry.filename
                if name.startswith("META-INF/") and name.endswith((".MF", ".SF", ".RSA", ".DSA", ".EC")):
                    continue
                data = original.read(entry)
                if name == "AndroidManifest.xml":
                    data = rename_manifest(data)
                if name in {"assets/app.js", "assets/core.js", "assets/live-catalog.js"}:
                    data = (ROOT / Path(name).name).read_bytes()
                if name.endswith("mooncat_launcher.png") or name in {"assets/logos/mooncat-phone.webp", "assets/logos/mooncat.png"}:
                    with Image.open(io.BytesIO(data)) as previous:
                        logo = brand.resize(previous.size, Image.Resampling.LANCZOS)
                    out = io.BytesIO()
                    logo.save(out, "WEBP" if name.endswith(".webp") else "PNG")
                    data = out.getvalue()
                rebuilt.writestr(entry, data)
        rebuilt.write(dex, "classes7.dex")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", type=Path, required=True)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--keystore", type=Path, required=True)
    parser.add_argument("--alias", required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    if hashlib.sha256(args.base.read_bytes()).hexdigest() != BASE_SHA256:
        parser.error("--base must be the exact Mobile v15 preview APK")
    android_jar = args.sdk / "platforms/android-36/android.jar"
    tools = args.sdk / "build-tools/36.0.0"
    with tempfile.TemporaryDirectory(prefix="mooncat-mobile-") as temporary:
        work = Path(temporary)
        classes, dex = work / "classes", work / "dex"
        classes.mkdir()
        dex.mkdir()
        main = ROOT / "stubs/dev/mooncat/mobile/MainActivity.java"
        activity = ROOT / "src/dev/mooncat/mobile/RaceActivity.java"
        run(args.jdk / "bin/javac", "--release", "8", "-classpath", android_jar, "-d", classes, main, activity)
        run(tools / "d8", "--min-api", "24", "--lib", android_jar, "--classpath", classes, "--output", dex,
            classes / "dev/mooncat/mobile/RaceActivity.class")
        unsigned, aligned = work / "unsigned.apk", work / "aligned.apk"
        package(args.base, unsigned, dex / "classes.dex")
        run(tools / "zipalign", "-P", "16", "-f", "4", unsigned, aligned)
        run(tools / "apksigner", "sign", "--v4-signing-enabled", "false", "--ks", args.keystore, "--ks-key-alias", args.alias,
            "--ks-pass", "env:MOONCAT_MOBILE_PREVIEW_STORE_PASSWORD", "--out", args.out, aligned)
        run(tools / "apksigner", "verify", args.out)
        badging = subprocess.check_output([tools / "aapt", "dump", "badging", args.out], text=True)
        if f"package: name='{TEST_ID}'" not in badging or f"launchable-activity: name='{ACTIVITY}'" not in badging:
            raise RuntimeError("Preview manifest did not contain the expected package and launcher")
        print(f"Verified {args.out} for {TEST_ID} ({ACTIVITY})")


if __name__ == "__main__":
    main()
