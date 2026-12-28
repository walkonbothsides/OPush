#!/usr/bin/env python3
"""Release tooling regression tests; synthetic files only, never publish."""
import copy
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import release_metadata as m


class MetadataTests(unittest.TestCase):
    TAG = "v9.8.7"
    CODE = 90807

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "magisk").mkdir()
        (self.root / "module").mkdir()
        (self.root / "module/Cargo.toml").write_text('[package]\nversion = "9.8.7"\n', encoding="utf-8")
        self.source = self.root / "magisk/module.prop"
        self.props = (f"id=opush_zygisk\nversion={self.TAG}\nversionCode={self.CODE}\n"
                      f"updateJson={m.UPDATE_URL}\n").encode()
        self.source.write_bytes(self.props)
        self.directory = self.root / "release"
        self.directory.mkdir()
        self.apk, self.module, *_ = (self.directory / n for n in m.asset_names(self.TAG))
        self.apk.write_bytes(b"synthetic APK; aapt2 mocked in unit tests")
        self.notes = self.root / "notes.md"
        self.notes.write_text("# Synthetic notes\n", encoding="utf-8")
        self.write_module()
        self.badging = (f"package: name='com.coloros.mcs' versionCode='{self.CODE}' "
                        "versionName='9.8.7'\n")
        patcher = patch.object(m.subprocess, "run")
        self.runner = patcher.start()
        self.addCleanup(patcher.stop)
        self.runner.return_value.stdout = self.badging

    def write_module(self, props=None, omit=None, wrong=None):
        with zipfile.ZipFile(self.module, "w") as z:
            z.writestr("module.prop", self.props if props is None else props)
            for abi, (elf_class, machine) in m.ABI_ELF.items():
                if abi == omit:
                    continue
                header = bytearray(64)
                header[:6] = b"\x7fELF" + bytes([elf_class, 1])
                struct.pack_into("<HH", header, 16, 3, machine if abi != wrong else 0)
                z.writestr(f"zygisk/{abi}.so", header)

    def prepare(self):
        return m.prepare(self.TAG, self.directory, self.notes, "aapt2", self.root)

    def verify(self):
        return m.verify(self.TAG, self.directory, "aapt2", self.root)

    def api(self, draft):
        return {
            "url": f"https://api.github.com/repos/{m.REPO}/releases/123",
            "tag_name": self.TAG, "draft": draft, "prerelease": False,
            "assets": [{
                "name": name, "state": "uploaded", "size": (self.directory / name).stat().st_size,
                "digest": "sha256:" + m.sha256(self.directory / name),
                "browser_download_url": f"{m.RELEASES}/download/{self.TAG}/{name}"
            } for name in m.asset_names(self.TAG)]
        }

    def test_prepare_is_idempotent_and_exact(self):
        self.assertEqual(self.prepare(), self.CODE)
        self.assertEqual(self.prepare(), self.CODE)
        self.assertEqual(self.verify(), self.CODE)
        self.assertEqual(json.loads((self.directory / m.UPDATE_NAME).read_bytes()),
                         m.expected_metadata(self.TAG, self.CODE))
        self.assertEqual((self.directory / m.CHANGELOG_NAME).read_bytes(), self.notes.read_bytes())
        self.assertEqual(len((self.directory / m.SUMS_NAME).read_text().splitlines()), 4)

    def test_wrong_or_duplicate_source_update_url(self):
        self.source.write_bytes(self.props.replace(m.UPDATE_URL.encode(), b"https://invalid.example"))
        with self.assertRaises(ValueError):
            self.prepare()
        self.source.write_bytes(self.props + b"updateJson=duplicate\n")
        with self.assertRaises(ValueError):
            self.prepare()

    def test_module_wrong_version_code_or_url_or_crlf(self):
        for props in (self.props.replace(b"90807", b"90806"),
                      self.props.replace(m.UPDATE_URL.encode(), b"https://invalid.example"),
                      self.props.replace(b"\n", b"\r\n")):
            with self.subTest(props=props):
                self.write_module(props)
                with self.assertRaises(ValueError):
                    self.prepare()

    def test_requires_all_correct_abis(self):
        for args in ({"omit": "x86"}, {"wrong": "arm64-v8a"}):
            with self.subTest(args=args):
                self.write_module(**args)
                with self.assertRaises(ValueError):
                    self.prepare()

    def test_rejects_cargo_tag_mismatch_and_prerelease(self):
        with self.assertRaises(ValueError):
            m.check_source(self.TAG + "-rc.1", self.root)
        (self.root / "module/Cargo.toml").write_text('[package]\nversion = "9.8.8"\n')
        with self.assertRaises(ValueError):
            self.prepare()

    def test_apk_badging_is_not_just_filename(self):
        for badging in (self.badging.replace("90807", "90806"),
                        self.badging.replace("9.8.7", "9.8.6"),
                        self.badging.replace("com.coloros.mcs", "other.app")):
            self.runner.return_value.stdout = badging
            with self.assertRaises(ValueError):
                self.prepare()

    def test_conflicting_metadata_not_overwritten(self):
        self.prepare()
        self.notes.write_text("Different notes", encoding="utf-8")
        before = (self.directory / m.CHANGELOG_NAME).read_bytes()
        with self.assertRaises(ValueError):
            self.prepare()
        self.assertEqual((self.directory / m.CHANGELOG_NAME).read_bytes(), before)

    def test_verify_rejects_wrong_json_type_and_url(self):
        self.prepare()
        data = m.expected_metadata(self.TAG, self.CODE)
        for changed in ({"versionCode": str(self.CODE)}, {"zipUrl": m.UPDATE_URL}):
            (self.directory / m.UPDATE_NAME).write_text(json.dumps({**data, **changed}))
            with self.assertRaises(ValueError):
                self.verify()

    def test_duplicate_json_key_fails_even_with_matching_checksums(self):
        self.prepare()
        duplicate = m.metadata_bytes(self.TAG, self.CODE).replace(
            b'"versionCode": 90807', b'"versionCode": 1, "versionCode": 90807')
        self.assertEqual(json.loads(duplicate), m.expected_metadata(self.TAG, self.CODE))
        (self.directory / m.UPDATE_NAME).write_bytes(duplicate)
        (self.directory / m.SUMS_NAME).write_bytes(m.sums_bytes(self.TAG, self.directory))
        with self.assertRaises(ValueError):
            self.verify()

    def test_checksum_rejects_changed_changelog_or_apk(self):
        self.prepare()
        (self.directory / m.CHANGELOG_NAME).write_text("tampered")
        with self.assertRaises(ValueError):
            self.verify()
        (self.directory / m.CHANGELOG_NAME).write_bytes(self.notes.read_bytes())
        self.apk.write_bytes(b"tampered")
        with self.assertRaises(ValueError):
            self.verify()

    def test_empty_changelog_is_rejected(self):
        self.notes.write_text("  \n")
        with self.assertRaises(ValueError):
            self.prepare()

    def test_verifies_uploaded_draft_and_latest(self):
        self.prepare()
        m.verify_github(self.TAG, self.directory, self.api(True), True)
        m.verify_github(self.TAG, self.directory, self.api(False), False)

    def test_github_state_and_assets_fail_closed(self):
        self.prepare()
        base = self.api(True)
        for name, value in (("tag_name", "v9.8.6"), ("draft", False), ("prerelease", True),
                            ("url", "https://api.github.com/repos/other/repo/releases/1")):
            with self.subTest(name=name):
                with self.assertRaises(ValueError):
                    m.verify_github(self.TAG, self.directory, {**base, name: value}, True)
        for name, value in (("state", "new"), ("size", 0), ("digest", None), ("name", "missing.zip")):
            with self.subTest(name=name):
                broken = copy.deepcopy(base)
                broken["assets"][0][name] = value
                with self.assertRaises(ValueError):
                    m.verify_github(self.TAG, self.directory, broken, True)
        broken = copy.deepcopy(base)
        broken["assets"].pop()
        with self.assertRaises(ValueError):
            m.verify_github(self.TAG, self.directory, broken, True)
        broken = self.api(False)
        broken["assets"][0]["browser_download_url"] = m.UPDATE_URL
        with self.assertRaises(ValueError):
            m.verify_github(self.TAG, self.directory, broken, False)


@unittest.skipUnless(os.name == "posix" and shutil.which("bash") and shutil.which("zip"),
                     "POSIX bash and zip required for packaging test")
class PackagingTests(unittest.TestCase):
    def test_build_sh_packages_crlf_version_and_update_url(self):
        # Real build.sh packaging, in a fresh synthetic directory; never clears user outputs.
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            script = root / "build.sh"
            script.write_bytes((m.ROOT / "build.sh").read_bytes().replace(b"\r\n", b"\n"))
            (root / "module").mkdir()
            (root / "module/Cargo.toml").write_bytes(b'[package]\r\nversion = "9.8.7"\r\n')
            libs = root / "magisk/zygisk"
            libs.mkdir(parents=True)
            props = (f"id=opush_zygisk\r\nversion=v9.8.7\r\nversionCode=90807\r\n"
                     f"updateJson={m.UPDATE_URL}\r\n").encode()
            (root / "magisk/module.prop").write_bytes(props)
            (root / "magisk/install.sh").write_bytes(b"#!/bin/sh\r\n")
            for abi, (elf_class, machine) in m.ABI_ELF.items():
                header = bytearray(64)
                header[:6] = b"\x7fELF" + bytes([elf_class, 1])
                struct.pack_into("<HH", header, 16, 3, machine)
                (libs / f"{abi}.so").write_bytes(header)
            env = {key: value for key, value in os.environ.items()
                   if not key.startswith(("opush_zygisk_", "MAGISK_BUILD_"))}
            env.update(opush_zygisk_SKIP_BUILD="true", opush_zygisk_PACKAGE_UNIVERSAL="true")
            subprocess.run(["bash", str(script)], cwd=root, env=env, check=True,
                           capture_output=True, text=True)
            package = root / "build/universal_OPlusZygisk_v9.8.7_release.zip"
            self.assertEqual(m.check_module(package, "v9.8.7", 90807), 90807)
            with zipfile.ZipFile(package) as z:
                self.assertEqual(z.read("module.prop"), props.replace(b"\r\n", b"\n"))
                self.assertIn("magisk-install.sh", z.namelist())
                self.assertNotIn("install.sh", z.namelist())


if __name__ == "__main__":
    unittest.main(verbosity=2)
