#!/usr/bin/env python3
"""Prepare and verify the five assets of an OPush stable release (no publishing)."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
REPO = "walkonbothsides/OPush"
RELEASES = f"https://github.com/{REPO}/releases"
UPDATE_NAME = "OPush-Zygisk-update.json"
CHANGELOG_NAME = "OPush-Zygisk-changelog.md"
SUMS_NAME = "SHA256SUMS.txt"
UPDATE_URL = f"{RELEASES}/latest/download/{UPDATE_NAME}"
ABI_ELF = {
    "arm64-v8a": (2, 183),
    "armeabi-v7a": (1, 40),
    "x86": (1, 3),
    "x86_64": (2, 62),
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_props(data):
    props = {}
    for line in data.decode("utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        key, sep, value = line.partition("=")
        require(sep and key and key not in props, f"Invalid/duplicate module.prop: {key}")
        props[key] = value
    return props


def check_props(props, tag):
    require(re.fullmatch(r"v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)", tag),
            "A stable vMAJOR.MINOR.PATCH tag is required")
    require(props.get("id") == "opush_zygisk", "Wrong module id")
    require(props.get("version") == tag, "module.prop version does not match release tag")
    code = props.get("versionCode", "")
    require(re.fullmatch(r"[1-9][0-9]*", code) and int(code) <= 2147483647,
            "Invalid module versionCode")
    require(props.get("updateJson") == UPDATE_URL, f"updateJson must equal {UPDATE_URL}")
    return int(code)


def check_source(tag, root=ROOT):
    source = read_props((root / "magisk/module.prop").read_bytes())
    code = check_props(source, tag)
    # Cargo's own package version, not a dependency's version.
    cargo = (root / "module/Cargo.toml").read_text(encoding="utf-8")
    package = re.search(r"(?ms)^\[package\]\s*\n(.*?)(?=^\[|\Z)", cargo)
    version = re.search(r'(?m)^version\s*=\s*"([^"]+)"\s*$', package.group(1)) if package else None
    require(version and "v" + version.group(1) == tag, "Cargo package version does not match release tag")
    return code


def check_module(path, tag, source_code):
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        require(len(names) == len(set(names)), "Duplicate module ZIP entries")
        require("module.prop" in names, "Module ZIP is missing module.prop")
        raw = z.read("module.prop")
        require(b"\r" not in raw and raw.endswith(b"\n"), "Packaged module.prop must use LF")
        code = check_props(read_props(raw), tag)
        require(code == source_code, "Packaged module versionCode differs from source")
        for abi, (elf_class, machine) in ABI_ELF.items():
            name = f"zygisk/{abi}.so"
            require(name in names, f"Universal module ZIP is missing {name}")
            with z.open(name) as lib:
                header = lib.read(20)
            require(len(header) == 20 and header[:4] == b"\x7fELF"
                    and header[4] == elf_class and header[5] == 1
                    and struct.unpack_from("<HH", header, 16) == (3, machine),
                    f"Wrong shared-library architecture: {name}")
        require(z.testzip() is None, "Module ZIP CRC check failed")
    return code


def check_apk(path, tag, code, aapt2):
    # Android SDK's aapt2 is deliberately used instead of guessing version from filename.
    result = subprocess.run([aapt2, "dump", "badging", str(path.resolve())],
                            check=True, capture_output=True, text=True,
                            encoding="utf-8", errors="replace")
    package = next((line for line in result.stdout.splitlines() if line.startswith("package: ")), "")
    fields = dict(re.findall(r"([A-Za-z]+)='([^']*)'", package))
    require(fields.get("name") == "com.coloros.mcs"
            and fields.get("versionName") == tag[1:]
            and fields.get("versionCode") == str(code),
            "APK package/versionName/versionCode does not match the module/release")


def asset_names(tag):
    return (f"OPush-{tag[1:]}.apk", f"OPush-Zygisk-{tag[1:]}.zip",
            UPDATE_NAME, CHANGELOG_NAME, SUMS_NAME)


def expected_metadata(tag, code):
    return {
        "version": tag,
        "versionCode": code,
        "zipUrl": f"{RELEASES}/download/{tag}/{asset_names(tag)[1]}",
        "changelog": f"{RELEASES}/download/{tag}/{CHANGELOG_NAME}",
    }


def metadata_bytes(tag, code):
    return (json.dumps(expected_metadata(tag, code), indent=2) + "\n").encode("utf-8")


def sha256(path):
    h = hashlib.sha256()
    with path.open("rb") as file:
        for block in iter(lambda: file.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def require_changelog(data):
    require(data.decode("utf-8").strip(), "Changelog must be nonempty UTF-8 Markdown")


def write_once(path, data):
    # Idempotent with identical content; never silently replace a conflicting release asset.
    if path.exists():
        require(path.read_bytes() == data, f"Conflicting existing asset: {path.name}; use a fresh directory")
    else:
        with path.open("xb") as file:
            file.write(data)


def check_primary_assets(tag, directory, aapt2, root=ROOT):
    source_code = check_source(tag, root)
    apk, module, *_ = asset_names(tag)
    code = check_module(directory / module, tag, source_code)
    check_apk(directory / apk, tag, code, aapt2)
    return code


def sums_bytes(tag, directory):
    return "".join(f"{sha256(directory / name)}  {name}\n"
                   for name in asset_names(tag)[:-1]).encode("utf-8")


def prepare(tag, directory, changelog, aapt2, root=ROOT):
    code = check_primary_assets(tag, directory, aapt2, root)
    notes = changelog.read_bytes()
    require_changelog(notes)
    write_once(directory / UPDATE_NAME, metadata_bytes(tag, code))
    write_once(directory / CHANGELOG_NAME, notes)
    write_once(directory / SUMS_NAME, sums_bytes(tag, directory))
    return verify(tag, directory, aapt2, root)


def verify(tag, directory, aapt2, root=ROOT):
    code = check_primary_assets(tag, directory, aapt2, root)
    require((directory / UPDATE_NAME).read_bytes() == metadata_bytes(tag, code),
            "Update JSON does not match the actual versioned module assets")
    require_changelog((directory / CHANGELOG_NAME).read_bytes())
    require((directory / SUMS_NAME).read_bytes() == sums_bytes(tag, directory),
            "SHA256SUMS.txt differs from local release assets")
    return code


def verify_github(tag, directory, release, draft):
    """Check an authenticated GitHub release API response before publication,
    or the public /releases/latest response after publication."""
    require(isinstance(release, dict) and release.get("tag_name") == tag
            and release.get("draft") is draft and release.get("prerelease") is False,
            "Wrong GitHub tag or release state; stable release required")
    require(str(release.get("url", "")).startswith(f"https://api.github.com/repos/{REPO}/releases/"),
            "Wrong GitHub repository")
    assets = release.get("assets", [])
    expected = asset_names(tag)
    require(isinstance(assets, list) and len(assets) == len(expected)
            and all(isinstance(a, dict) for a in assets), "GitHub release asset count differs")
    by_name = {asset.get("name"): asset for asset in assets}
    require(set(by_name) == set(expected), "Missing, duplicate or unexpected GitHub release asset")
    for name in expected:
        asset = by_name[name]
        path = directory / name
        require(asset.get("state") == "uploaded"
                and type(asset.get("size")) is int
                and asset["size"] == path.stat().st_size
                and asset.get("digest") == "sha256:" + sha256(path),
                f"GitHub asset is incomplete or differs: {name}")
        if not draft:
            require(asset.get("browser_download_url") == f"{RELEASES}/download/{tag}/{name}",
                    f"Unexpected public download URL: {name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("check-source").add_argument("tag")
    for name in ("prepare", "verify"):
        args = commands.add_parser(name)
        args.add_argument("tag")
        args.add_argument("directory", type=Path, help="Directory with the two formally named artifacts")
        args.add_argument("--aapt2", default=os.environ.get("AAPT2", "aapt2"))
        if name == "prepare":
            args.add_argument("--changelog", type=Path, required=True)
        else:
            group = args.add_mutually_exclusive_group()
            group.add_argument("--draft-json", type=Path, help="Authenticated GitHub draft API response")
            group.add_argument("--latest-json", type=Path, help="Public GitHub /releases/latest API response")
    args = parser.parse_args()
    try:
        if args.command == "check-source":
            code = check_source(args.tag)
        elif args.command == "prepare":
            code = prepare(args.tag, args.directory, args.changelog, args.aapt2)
        else:
            code = verify(args.tag, args.directory, args.aapt2)
            if args.draft_json or args.latest_json:
                release = json.loads((args.draft_json or args.latest_json).read_bytes())
                verify_github(args.tag, args.directory, release, draft=args.draft_json is not None)
        print(f"Verified {args.command}: {args.tag} ({code})")
    except (OSError, ValueError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Release validation failed: {error}\n")


if __name__ == "__main__":
    main()
