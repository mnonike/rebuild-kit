#!/usr/bin/env python3
"""Embed a freshly compiled MODULI Android native shell into the MODULI editor HTML."""
from __future__ import annotations
import argparse, base64, hashlib, re, sys, zipfile
from pathlib import Path

REQUIRED_DEX_MARKERS = [
    b"requestDeclaredPermissions",
    b"dispatchPermissionStatus",
    b"READ_MEDIA_VISUAL_USER_SELECTED",
    b"moduli-permissions-changed",
    b"onResume",
]

def fail(message: str) -> None:
    raise SystemExit("ERROR: " + message)

def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--html", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if not args.apk.is_file() or not args.html.is_file():
        fail("APK or MODULI HTML source file was not found.")
    apk_bytes = args.apk.read_bytes()
    try:
        with zipfile.ZipFile(args.apk) as apk:
            names = set(apk.namelist())
            for required in ("AndroidManifest.xml", "classes.dex", "resources.arsc"):
                if required not in names:
                    fail(f"Compiled shell APK is missing {required}.")
            dex_blobs = [apk.read(name) for name in sorted(names) if re.fullmatch(r"classes(?:[0-9]+)?\.dex", name)]
            manifest = apk.read("AndroidManifest.xml")
    except zipfile.BadZipFile:
        fail("The Gradle output is not a valid APK/ZIP archive.")
    missing = [marker.decode("ascii") for marker in REQUIRED_DEX_MARKERS if not any(marker in dex for dex in dex_blobs)]
    if missing:
        fail("Compiled DEX does not contain the expected permission bridge markers: " + ", ".join(missing))
    if not any(b"Lcom/moduli/runtime/MainActivity;" in dex for dex in dex_blobs):
        fail("Compiled DEX does not contain com.moduli.runtime.MainActivity.")
    html = args.html.read_text(encoding="utf-8")
    pattern = re.compile(r"(<script\b(?=[^>]*\bid=['\"]moduli-android-shell['\"])[^>]*>)(.*?)(</script\s*>)", re.I | re.S)
    matches = list(pattern.finditer(html))
    if len(matches) != 1:
        fail(f"Expected one embedded Android shell tag; found {len(matches)}.")
    digest = hashlib.sha256(apk_bytes).hexdigest()
    encoded = base64.b64encode(apk_bytes).decode("ascii")
    m = matches[0]
    opening = m.group(1)
    opening = re.sub(r"data-sha256=['\"][^'\"]*['\"]", f'data-sha256="{digest}"', opening, count=1)
    opening = re.sub(r"data-bytes=['\"][^'\"]*['\"]", f'data-bytes="{len(apk_bytes)}"', opening, count=1)
    if "data-moduli-native-api=" in opening:
        opening = re.sub(r"data-moduli-native-api=['\"][^'\"]*['\"]", 'data-moduli-native-api="2"', opening, count=1)
    else:
        opening = opening[:-1] + ' data-moduli-native-api="2">'
    updated = html[:m.start()] + opening + encoded + m.group(3) + html[m.end():]
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(updated, encoding="utf-8")
    # Read back and validate exact embedded bytes and metadata.
    check = args.output.read_text(encoding="utf-8")
    cm = pattern.search(check)
    if not cm or base64.b64decode(re.sub(r"\s+", "", cm.group(2))) != apk_bytes:
        fail("Re-read check of embedded APK failed.")
    if f'data-sha256="{digest}"' not in cm.group(1) or 'data-moduli-native-api="2"' not in cm.group(1):
        fail("Embedded shell metadata did not validate.")
    print(f"Embedded updated native shell: {len(apk_bytes)} bytes; SHA-256 {digest}")
    print(f"Output HTML: {args.output} ({args.output.stat().st_size} bytes)")

if __name__ == "__main__":
    main()
