# BetterStremio TV — experimental patcher
First native TV compatibility prototype, NOT a production release. Pinned to the official Stremio Android TV 1.10.4 ARM / ARM64 APKs listed below. No root, hooking framework or modifications to Android's security controls are used. Original downloaded APKs are read-only inputs; output is signed with your own key.

## What works in the prototype
- Existing official native UI and video engines retained; adds a native BetterStremio action and transparent plugin WebView on the player fragment, plus a BetterStremio Settings tab.
- Existing manager and toolkit code reused, with player API redirected to the native Player / PlaybackManager. Native position/duration converted from milliseconds to seconds, media identity from player metadata. Play/pause/seek commands gated on the current episode identity.
- Original Skip Intro and Watch Party JavaScript shipped unchanged; both disabled by default, and can be enabled in native Settings. IntroDB metadata GET uses an HTTPS allowlisted bridge with bounded responses and no redirects.
- Stremio’s native Compose section list, switch rows and action rows render plugin schemas in Settings. Native Android text-entry dialogs support relay URLs and other player text fields. The player WebView contains only plugin overlays.
- Auto Pick Source is present but explicitly blocked: its desktop selectors and detail-page navigation need a native stream-list adapter. Desktop CSS themes and OS-native IPC are not supported. Arbitrary desktop plugin compatibility is not guaranteed. Only bundle trusted scripts: plugins are code, not sandboxed from other plugins.
- Separate TV JavaScript runtime updates are supported in v0.3; desktop updater cannot patch this APK. Future native releases must use the same APK signing key and compatible version codes.

## Installing
The test APK uses the Stremio package name, com.stremio.one, signed with a temporary development certificate. It cannot be installed over official Stremio, so use a spare device/test environment to avoid losing app data. Uninstalling official Stremio removes its local app data; reinstall official from its official source if needed. No bypass for package signing or device restrictions is included. On Fire OS / Android TV with support for sideloading, enable installation for the installer you choose. Vega OS cannot run Android APKs. ARM (32-bit) and ARM64 (64-bit) files differ; determine the supported ABI using `adb shell getprop ro.product.cpu.abilist`. Then `adb install path-to-apk`. Open Stremio, start a movie with an authorized source, open Stremio Settings → BetterStremio and enable a plugin. In the player, reveal its native controls and select the add-on icon. Back or Back to video returns focus to native player. The testing APK signing key is not supplied; for maintainable updates build your own APK with your own persistent key from the outset.

## Build your own patched APK (Windows PowerShell)
Requirements: Python 3, Node.js 22+, Java 17+ with keytool, Android SDK Build Tools 35+ (apksigner and zipalign), and Apktool 2.11.1 JAR. The compiled bridge is included at runtime-dex/classes.dex so there is no Android Java compilation required to run the patcher. Do not run patch.py against an APK other than the two pinned official builds: it refuses unexpected hashes. The APK is never redistributed by the patcher itself.

Official originals:
- ARM64: https://dl.strem.io/android/v1.10.4-androidTV/com.stremio.one-1.10.4-33145732-arm64-v8a.apk
- ARM: https://dl.strem.io/android/v1.10.4-androidTV/com.stremio.one-1.10.4-31048580-armeabi-v7a.apk

Download Apktool from https://github.com/iBotPeaches/Apktool/releases/tag/v2.11.1 and name it apktool.jar. Install Android SDK Build Tools in Android Studio's SDK Manager. In this folder:

```powershell
$env:BS_KEY_PASSWORD = Read-Host "Password for your signing key"
keytool -genkeypair -keystore betterstremio-tv.p12 -storetype PKCS12 -alias betterstremio -storepass:env BS_KEY_PASSWORD -keypass:env BS_KEY_PASSWORD -dname "CN=BetterStremio TV" -keyalg RSA -keysize 2048 -validity 3650
python patch.py .\stremio-tv-arm64.apk .\BetterStremio-TV.apk --apktool .\apktool.jar --build-tools "$env:LOCALAPPDATA\Android\Sdk\build-tools\35.0.0" --keystore .\betterstremio-tv.p12
Remove-Item Env:BS_KEY_PASSWORD
```
Use the existing keystore for later releases; do not generate a new one each build. Keep it private and back it up securely. Patch script verifies original signature, exact SHA-256, unique method patterns, rebuilds only one DEX, adds the bridge DEX and overlay, aligns, signs, and verifies final APK. The synthetic DEX-only APKTool intermediate can issue a raw manifest warning; final original binary manifest is used byte-for-byte.

## Plugins
Copy additional trusted `*.plugin.js` files to runtime/plugins before patching. The builder validates JavaScript syntax and packages them into the local overlay. Do not expect plugins using native desktop file access, desktop React internals, or original Stremio DOM to work. The loader uses a narrow native bridge; there is no automatic downloading or evaluating remote plugins. Existing plugins use the same toolkit settings/storage/DOM APIs inside the TV overlay.

## Rebuild the native bridge
Install the Android SDK platform 35, Build Tools 35, JDK, then compile:
```powershell
mkdir classes
mkdir runtime-dex
$sources = Get-ChildItem src,stubs -Recurse -Filter *.java | ForEach-Object FullName
javac -source 8 -target 8 -classpath "$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar" -d classes $sources
$classes = Get-ChildItem classes\com\betterstremio\tv -Recurse -Filter *.class | ForEach-Object FullName
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\35.0.0\d8.bat" --min-api 24 --lib "$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar" --classpath classes --output runtime-dex $classes
```

## Automated verification
`npm install` and `npm test` in runtime/ (JSDOM; requires Node 22). Tests the original Skip Intro and Watch Party plugin JS in the generated overlay with mocked native state and IntroDB results; confirms visible skip button sends 65s seek, Watch Party opens its lobby and unavailable Auto Pick Source is blocked. This is not a physical TV test. The native Android lifecycle, remote controls, reflection, relay networking and playback synchronization still need device testing. No claims of successful TV installation or playback are made. Stremio v1.12.0 was announced later than this inspected download; no newer TV version is supported by this hash-pinned patch.

# v0.4.0 — app-wide Fire TV remote shortcuts

Install this native APK once over the matching v0.3.0 APK with adb install -r.
The test signing certificate and original version code are unchanged.

- Menu single press: forwarded to the original app after the 350 ms double-tap window.
- Hold Menu (three lines) for 550 ms: opens the native BetterStremio settings tab from
  the main app, or opens the BetterStremio player actions during playback.
- Double-tap Menu within 350 ms: opens Watch Party chat and the TV keyboard when
  a room is connected. If there is no room, opens the Watch Party lobby; if the
  plugin is disabled, shows a short enable-plugin hint.
- Double-tap again or press Back to hide chat and return focus. Back while the
  Android keyboard dialog is open dismisses that dialog first. Existing collapse,
  movement, idle composer, and Hide chat room control remain.
- The plugin overlay is activity-scoped rather than player-fragment-scoped; the
  room stays connected when navigating between main screens and movies, until
  the activity is destroyed, plugin disabled, or relay session is disconnected.
  Remote keys are intercepted only while BetterStremio is interactive, except
  the Menu gesture; playback commands cannot run outside an attached player.
- Native settings changes sync to the active plugin when opening a shortcut or
  entering playback; runtime downloads now take effect when restarting Stremio.

This patch modifies the original classes5.dex MainActivity and classes6.dex
player/settings hooks. The official resources, manifest and native libraries
remain unchanged. The MenuGesture Java state machine and ten dependency-free
simulated Watch Party tests passed, including sending chat from the main menu
and player over the same connection. Physical Fire TV remote events, navigation
and focus still need verification on-device. The existing optional JSDOM/Chromium
tests were not rerun in this build environment. A system-intercepted Menu gesture
cannot be handled by the app.

## Runtime update publishing
Runtime updates do not replace or reinstall the APK. They update only the JS overlay, toolkit, native settings schema, and compatible plugins. The native bridge protocol must remain version 3. The native APK still needs an in-place upgrade for native changes. Update checks automatically run when entering Settings → BetterStremio or playing a video, at most hourly per running app, and there is a manual Check for updates button. A verified download is applied after restarting Stremio, never forcibly reloads a movie.

- Change the version in runtime/release.json to the next TV runtime version (e.g. 0.4.1).
- Run `node runtime/build-overlay.mjs`.
- Publish the generated BetterStremio-TV-Runtime.json on a stable GitHub release tagged `tv-v0.4.1`.
- Set `--latest=false` to keep desktop releases separate.
- GitHub asset metadata must have the SHA-256 digest; the updater checks exact repository, URL, tag, version, protocol, size and digest. It does not downgrade; network or validation failures leave the current runtime untouched. The local cache is committed with Android AtomicFile.

Example:
```powershell
gh release create tv-v0.4.1 BetterStremio-TV-Runtime.json --repo murdaware/BetterStremio --latest=false --title "BetterStremio TV 0.4.1" --notes "TV plugin runtime update"
```

The update asset is trusted executable JavaScript; protect repository publishing credentials. The public repo's release history is queried (latest 30 releases), so keep TV releases within that window. This build has not been tested on a physical TV; native Compose placement and remote focus need real-device verification. Test JS uses simulated native key events and playback state, not a live Android player. GitHub releases are not published automatically.


# v0.5.0 — built-in APK updates

This one-time bootstrap APK adds the native Android installer integration and the
REQUEST_INSTALL_PACKAGES permission. Install it over the existing matching-ABI
BetterStremio build (same signing certificate). After that, no ADB is required
for compatible self-updates. Android/Fire OS still requires user authorization
for unknown app sources and a system installation confirmation; managed devices
or vendor OS policies can prohibit installs. No silent-install or permission
bypass is attempted.

## Use on TV

1. Hold Menu from the home screen to open BetterStremio settings.
2. In BetterStremio TV there are separate Runtime and APK Check rows.
3. Select APK Check to find a newer published stable TV release with an
   architecture-matched APK. Select Download & install.
4. If prompted, allow installs from Stremio / BetterStremio (Fire TV: My Fire TV
   > Developer Options > Install unknown apps, where supported), return and
   Check again. Confirm installation in the operating system installer.
5. Reopen Stremio once it is installed. Runtime updates still use the separate
   Runtime Check row and require an app restart.

The APK update verifies HTTPS download URL and redirects, release size and
SHA-256 digest supplied by GitHub, exact package name, installed signer set,
architecture, APK version marker, and non-downgrade before requesting the
Android PackageInstaller session. The system verifies the APK again and
requires consent. The download is streamed into private app cache and removed
after staging. The installer result receiver is explicit and not exported.

## Release publishing

Keep the original test signing key or your own persistent signing key (not
included in this archive). APKs signed with different certificates cannot
upgrade an installed build. When building a new native release, change
runtime/release.json and Update.BASE in Update.java to the matching version,
recompile the native bridge using the README instructions, and build both
original APK architectures using patch.py. The patcher adds the signed APK
version/ABI marker from runtime/release.json. Use the exact names:
BetterStremio-TV-v0.5.1-ARM.apk, BetterStremio-TV-v0.5.1-ARM64.apk, and optionally
BetterStremio-TV-Runtime.json.

From the folder containing those files:

    gh release create tv-v0.5.1 BetterStremio-TV-v0.5.1-ARM.apk BetterStremio-TV-v0.5.1-ARM64.apk BetterStremio-TV-Runtime.json --repo murdaware/BetterStremio --latest=false --title "BetterStremio TV 0.5.1" --notes "Native and runtime update"

Publish releases (not drafts or prereleases). If only changing plugins, use
the original runtime-only release flow and do not include an APK. GitHub must
supply SHA-256 asset digests. The updater will not install the same or older
BetterStremio APK version.

## Verification and limitations

The patcher modifies only classes5.dex, classes6.dex, and the AndroidManifest
string pool/permission/non-exported receiver; all original libraries/resources
are preserved. The new classes10.dex and signed version marker are added.
The APK release-policy tests, remote-gesture tests and ten Watch Party
simulation tests pass. Android PackageInstaller confirmation, permission
screens and the actual remote flow have not been tested on real Fire TV
hardware; no GitHub release has been published by this build.
