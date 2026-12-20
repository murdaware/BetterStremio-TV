# BetterStremio TV Manager 0.1.0
Standalone Android TV / Fire TV prototype. Repository: `murdaware/BetterStremio-TV` (separate from desktop BetterStremio).

## Install and use
1. Keep/install the official monolithic Stremio **Android TV 1.10.4** APK (ARM or ARM64, exact two inspected builds).
2. Sideload the Manager APK, package `com.betterstremio.manager`. Open it, grant permission to install unknown apps if asked.
3. Select **Build / Update BetterStremio**. Manager copies/patches the readable installed base APK, signs with an AndroidKeyStore RSA key created on that device, verifies it and requests Android installation approval.
4. Open BetterStremio (package `com.bstremio.tv`), sign in and enable compatible plugins under Settings > BetterStremio. Do not uninstall Manager: uninstalling it can destroy the device signing key. Original Stremio and older BetterStremio (same original package ID) are not migrated; if the original package is a modified APK, its hash is rejected.
5. When Stremio changes update it normally, open Manager and select Build / Update again. It checks GitHub for signed compatible patch packs. Original data is not read, altered or copied. On Android TV, use one player at a time because the native streaming services may conflict on localhost ports.

## Compatibility
Supported original files:
- https://dl.strem.io/android/v1.10.4-androidTV/com.stremio.one-1.10.4-31048580-armeabi-v7a.apk
- https://dl.strem.io/android/v1.10.4-androidTV/com.stremio.one-1.10.4-33145732-arm64-v8a.apk

Unknown hashes, split APKs, unreadable installed APKs, insufficient storage, and unsupported builds fail safely. New upstream versions **require new patch definitions**, not a new Manager APK when the pack protocol remains compatible. Fire OS / Android installation consent and OEM policies still apply. Vega OS is unsupported.
The manager includes both existing Watch Party and Skip Intro JS payloads unchanged and the native player bridge. Auto Pick Source remains explicitly unsupported on TV (desktop DOM selectors). Other arbitrary desktop JS plugins may require native adapters. Existing TV plugin preferences are separate for the new package. Watch Party simulation tests passed; actual TV installation, AndroidKeyStore APK signing, TV focus and playback have not been tested on physical hardware.

## Patch pack
`assets/BetterStremio-TV-PatchPack.zip` is a compressed COPY/literal delta for two exact official APKs, plus new plugin runtime files. It contains no complete original APK. The manager checks original SHA-256, each patched entry hash, resulting package ID, local APK signature, and Android installation approval. It renames manifest authorities, relevant package references, resource table package, and launcher label/artwork; native libraries and original app functionality remain intact in the reconstructed APK. The clone's native update menu opens Manager; JS runtime updates use the separate TV repository and the usual `tv-vX.Y.Z` tag (runtime JSON only). The manager checks TV patch tags `tv-patch-vX.Y.Z`, accepts only patch packs signed with the pinned publisher certificate `assets/patch-publisher.der`, and falls back to bundled/cached compatible patches when offline. The earlier project signing key is used only to sign the Manager APK and detached patch packs; it is **not** included or used for device clone signing. Every device has its own non-exportable key.
Use a stable patch release with both exact asset names:
```powershell
gh release create tv-patch-v0.1.0 assets/BetterStremio-TV-PatchPack.zip assets/BetterStremio-TV-PatchPack.zip.sig --repo murdaware/BetterStremio-TV --title "TV patches 0.1.0" --notes "Pinned Stremio TV 1.10.4 patch support"
```
The release repository needs to be publicly readable for TV clients (or use a separate public release repository with a future manager configuration change). No GitHub repository was created or release published by this build.

## Rebuild manager on Windows
Python 3.9+, JDK 17+, Android SDK platform 35 and Build Tools 35.0.0. The signed pack and public cert are included. Set signing password in the environment securely (do not put it into a tracked file).
```powershell
$env:BS_KEY_PASSWORD = Read-Host "Existing signing password"
python build_manager.py --sdk "$env:LOCALAPPDATA\Android\Sdk" --keystore .\betterstremio-tv.p12 --output .\BetterStremio-TV-Manager.apk
Remove-Item Env:BS_KEY_PASSWORD
```
Use the same publisher signing key for manager updates. The original test key was provided to the owner separately. For a fresh independent publisher, pin that publisher's certificate and sign the pack with their private key before building Manager.

## Produce a compatible pack for a new upstream build
The `patcher/` folder contains the existing JavaScript plugins, native hooks, bridge sources and exact-hash Python patcher. The included `runtime-dex/classes.dex` is the Manager-aware native bridge (the ADB-based APK updater has been redirected to Manager; GitHub JS runtime updates use BetterStremio-TV). Build temporary patched ARM/ARM64 APKs with the original patcher instructions, never install them over vanilla. New original versions must be independently inspected and verified; update hash pins and smali patterns as needed. Recompile the bridge for native-source changes. Use `prepare_clone_dex.py` to reassemble classes5 with the clone package/provider substitutions. Build the branding archive with AAPT:
```powershell
mkdir work
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\35.0.0\aapt.exe" package -f -M AndroidManifest.xml -S res -I "$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar" -F work\branding.apk
python prepare_clone_dex.py path\to\BetterStremio-TV-v0.5.0-ARM.apk path\to\apktool.jar work\classes5.dex
python -m pip install pillow
python make_pack.py --original-dir path\to\official-apks --patched-dir path\to\temporary-patched-apks --classes5 work\classes5.dex --bridge patcher\runtime-dex\classes.dex --branding work\branding.apk --native-version 0.5.0 --version 0.1.1
```
Assumes the same exact classes5/6 DEX across ARM and ARM64, as verified for 1.10.4; different layouts need a new patch recipe. The pack generator should ONLY be run on versions whose manifest/resources and patch anchors have been inspected. Verify both output variants before publishing.
Sign pack using the existing publisher key (same as pinned cert):
```powershell
$env:BS_KEY_PASSWORD = Read-Host "Signing password"
java SignPack.java betterstremio-tv.p12 assets/BetterStremio-TV-PatchPack.zip assets/BetterStremio-TV-PatchPack.zip.sig
Remove-Item Env:BS_KEY_PASSWORD
gh release create tv-patch-v0.1.1 assets/BetterStremio-TV-PatchPack.zip assets/BetterStremio-TV-PatchPack.zip.sig --repo murdaware/BetterStremio-TV
```
Before publishing, verify the detached signature and test on actual supported TVs. Pack version must be incremented; no over-the-air APK patch can make an untested upstream version compatible automatically.
