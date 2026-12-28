# OPush 伪装模块

This module follows the OPlusZygisk architecture and hooks Android property
reads inside selected app processes through Zygisk. It masks only the OPPO /
OPlus compatibility properties listed in `magisk/defaults/device.conf`.

By default no ordinary app is selected for model spoofing. On OxygenOS with
the official `com.heytap.mcs` provider and no OPush APK (`com.coloros.mcs`),
only the two CN market-region properties in the official provider process are
overridden; ordinary app rules are ignored. When OPush is installed, explicitly
configured app/process rules are enabled instead. `spoof=off` disables both
modes. Unreadable or invalid device-wide package inventory fails closed.

Upgrading clears an exact legacy factory target list only after backing up the
original as `app.conf.legacy-default-v1.0.14.bak` in the configuration directory.
Existing settings, explicit writes and custom/mixed rules are preserved; review
any inherited targets in OPush's target editor. The new default contains no
target rules.

Values are loaded from `/data/adb/opush_zygisk/device.conf`, so the module
can use the exact values extracted from the target factory firmware without
rebuilding the native library. Do not use guessed values for production.

Build from the module root with the included `build.sh`; set
`opush_zygisk_BUILD_ABIS=arm64-v8a` for the connected ARM64 device.

Android installer scripts and configuration files must use LF line endings.
The repository attributes enforce LF on checkout, and `build.sh` normalizes
the staged text files before packaging. Run `sh scripts/test_installer.sh`
to verify KernelSU installation without the optional cut helper and confirm
that existing user configuration is preserved.

## KernelSU / Magisk update feed and stable releases

The packaged `module.prop` declares the stable update feed:
`https://github.com/walkonbothsides/OPush/releases/latest/download/OPush-Zygisk-update.json`.
KernelSU and Magisk consume the same JSON. Its version and integer versionCode
come from the actual universal module ZIP, not a separately edited version
file. The ZIP and Markdown changelog URLs name the precise stable release tag.
Users of v1.0.15 or earlier must install the first version containing this
field manually; do not edit an installed module's metadata. Drafts and
prereleases must not become the latest stable release. Bump the APK and module
versionCode together to a value greater than the currently stable release.

For **every new stable release**, after the APK and all four native ABIs have
been built, tested, signed/verified, and named exactly as before
(`OPush-<version>.apk`, `OPush-Zygisk-<version>.zip`), run the following from the
repository root. Set TAG to the actual new tag, OUT to a new release output
directory with both files, AAPT2 to the Android SDK build-tools executable,
and NOTES to the UTF-8 Markdown changelog. These commands require Python 3,
the Android SDK, and (for publication) an authenticated GitHub CLI.

```sh
bash zygisk/scripts/check_release_tag.sh "$TAG"
python3 zygisk/scripts/release_metadata.py prepare "$TAG" "$OUT" \
  --aapt2 "$AAPT2" --changelog "$NOTES"
```

The helper checks the APK package and version using aapt2, the universal
module's four ELF architectures, archive integrity and exact module metadata.
It emits `OPush-Zygisk-update.json`, `OPush-Zygisk-changelog.md` and
`SHA256SUMS.txt` (all four distributable files). It refuses conflicting output.
The normal APK signature, ABI symbol, installer and source/commit checks
remain required.

After pushing the reviewed commit and verified tag normally, **upload all five
assets to a draft**. Never publish the JSON ahead of the ZIP by committing a
mutable Raw GitHub update file. Use the actual version, not a placeholder:

```sh
gh release create "$TAG" --verify-tag --draft --title "OPush $TAG" \
  --notes-file "$OUT/OPush-Zygisk-changelog.md" \
  "$OUT/OPush-${TAG#v}.apk" "$OUT/OPush-Zygisk-${TAG#v}.zip" \
  "$OUT/SHA256SUMS.txt" "$OUT/OPush-Zygisk-update.json" \
  "$OUT/OPush-Zygisk-changelog.md"

gh api --paginate 'repos/walkonbothsides/OPush/releases?per_page=100' \
  --jq ".[] | select(.tag_name == \"$TAG\" and .draft)" > "$OUT/draft-api.json"
python3 zygisk/scripts/release_metadata.py verify "$TAG" "$OUT" \
  --aapt2 "$AAPT2" --draft-json "$OUT/draft-api.json" &&
  gh release edit "$TAG" --draft=false --prerelease=false --latest

gh api repos/walkonbothsides/OPush/releases/latest > "$OUT/latest-api.json"
python3 zygisk/scripts/release_metadata.py verify "$TAG" "$OUT" \
  --aapt2 "$AAPT2" --latest-json "$OUT/latest-api.json"
```

The draft check fails closed unless every uploaded asset has the exact size
and GitHub SHA-256 digest. Once public, explicitly verify the stable feed URL
returns the new JSON, download the exact tagged APK, ZIP and changelog and
compare their checksums. Do not mark unrelated/incomplete releases as latest
or retarget a published release. Before publishing the first feed-enabled
release the stable update URL does not exist yet.

Run `python3 zygisk/scripts/test_release_metadata.py` for local release-tool
regression tests (no network, publishing or device changes).

Based on MiPushZygisk by magisk317 (GPL-3.0-only). The bundled
zygisk-api bindings by Paskal Sitepu are licensed under 0BSD.
