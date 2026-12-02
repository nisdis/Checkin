# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this repo is

Two unrelated projects share this repo:

- **`tv-launcher/`**: the active project. It's a custom home-screen app for a generic Android TV box (Amlogic **S905W2**, 4 GB RAM / 32 GB eMMC, uncertified "Android TV").
- **Everything else** (`App/`, `android/`, `ios/`, `index.*.js`, `__tests__/`): a legacy React Native 0.40 + Firebase "Checkin" app from 2017. The owner says it has no value for current work. Don't modify it or build on it.

## tv-launcher

### Build
There is no Gradle wrapper and no local Android SDK is assumed. The APK is built in CI:
- `.github/workflows/tv-launcher.yml` runs `gradle assembleRelease` (Gradle 8.10.2, JDK 17, AGP 8.7.3) on pushes touching `tv-launcher/**` and uploads the `tv-launcher-apk` artifact.
- Signing: CI decodes the `TV_KEYSTORE_B64` secret into a keystore and passes `TV_KEYSTORE_PATH`/`TV_KEYSTORE_PASSWORD` to Gradle (`app/build.gradle`), so every build has the same signature and `adb install -r` updates in place. Without the secret it falls back to the debug key, which CI regenerates per run, so updates then fail with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Never commit a keystore (`*.jks` is gitignored). The workflow logs the signing certificate.
- Locally: `cd tv-launcher && gradle assembleRelease` (needs an Android SDK with platform 34), or open `tv-launcher/` in Android Studio.
- Quick compile check without the SDK: compile with `javac -cp android-all.jar`, using Robolectric's `org.robolectric:android-all:14-robolectric-10818077` from Maven Central, plus a stub `R.java`.

There are no automated tests. The home UI can be checked in a desktop browser or with Playwright by opening `app/src/main/assets/home/index.html` directly. `app.js` swaps in a mock `TV` bridge when `window.TV` is absent, and arrow keys, Enter, Escape (Back) and ContextMenu (Menu) simulate the remote.

### Architecture
- **The UI is a web page; the Java side is a thin host.** `MainActivity` is a fullscreen WebView loading `file:///android_asset/home/index.html`. It's registered for both HOME and LEANBACK_LAUNCHER.
  - The home screen shows **only** the main tiles in `config.js` (Netflix, Prime Video, JioHotstar, YouTube / Jellyfin, Browser, Apps, laid out as two rows of four), plus the clock. Every other app lives in the **Apps panel**, a full-screen layer opened by the Apps tile (`action: "apps"`). It shows `panelItems` first (Settings, DRM check), then the app grid. Back closes it, and Home closes everything.
  - Focus is scoped to the topmost open layer (dialog → panel → home) by `activeLayer()` in `app.js`.
  - `config.js` defines the tiles and the panel items.
  - `app.js` does the rendering and spatial D-pad navigation (edge-based nearest-neighbour, which avoids tiles in other rows).
  - `style.css` uses only vw/vh units, so the same layout fits 720p and 1080p.
- **JS ↔ native bridge** is `MainActivity.Bridge`, exposed to the page as `window.TV`: `firstInstalled`, `launchApp`, `openWeb`, `openWebApp` (key, url, ua, cursor, emeShim, nav, codecs), `openPlayStore`, `openSettings`, `openDrmCheck`, `openAppInfo`, `listApps`, `appIcon`, `toast`.
  - Key events the page can't see are forwarded as JS hooks: Back → `onBackPressed`, Menu → `onMenuPressed`, Home while already home → `onHomePressed` (via `onNewIntent`), and resume → `onLauncherResume`, which re-renders so newly installed or removed apps appear.
  - The launcher swallows Back and never finishes itself.
- **App icons are not passed through the bridge.** `TV.appIcon(pkg)` returns `https://icon.invalid/<pkg>`, which `MainActivity.shouldInterceptRequest` serves as a WEBP (max 320x180, LRU-cached). It's a reserved TLD, so it never hits the network.
- **Performance on a slow GPU:** focus effects animate only `transform`/`opacity` (the ring is a `::after` box-shadow faded via opacity). Don't animate `box-shadow` or add `will-change` to every tile. `onLauncherResume` rebuilds the app grid only when the app-list signature changes.
- **Security boundary:** the bridge exists only in the home WebView. Any navigation to a non-`file:///android_asset/` URL is redirected to `BrowserActivity`, which has no bridge, no file access, and grants only `PROTECTED_MEDIA_ID`. Keep it that way when adding bridge methods.
- **`BrowserActivity`** is the TV browser.
  - **Web tiles run like apps.** `TV.openWebApp(tileId, ...)` starts `BrowserActivity` with data `tvweb://<tileId>` and `FLAG_ACTIVITY_NEW_DOCUMENT`, so each site has its own task. Home leaves it in the background, and opening the tile again resumes the same page without reloading it. Back at the first page calls `moveTaskToBack` instead of `finish`. `onStop` pauses any `<video>`/`<audio>` and flushes cookies, and `onPause` flushes cookies too. Plain `openWeb` links (no key) still close on Back. Logcat tag `TvBrowser` logs the cookie count per page load (names/values are never logged).
  - **D-pad mode** (`nav: "dpad"` in `config.js`, intent extra `nav`; used by Netflix, Prime, Hotstar and Jellyfin): `assets/browser/dpad-nav.js` is injected at document start (falling back to `onPageFinished` on WebViews without it) and skips iframes. Arrow keys move an overlay highlight between clickable elements: links, buttons, form fields, ARIA roles, tabindex, and the outermost `cursor:pointer` element of a subtree (sites render tiles as plain divs). Scoring is edge-gap based, so wide banners count as aligned. Enter dispatches pointer/mouse down/up plus click on the **deepest element at the selected tile's centre** (`elementFromPoint`, when it's inside the tile), like a real mouse click. Jellyfin's delegated handlers look for an inner `[data-action]` button in `e.target`, so clicking the outer card box did nothing. It stays out of the way while typing (Left/Right) and in fullscreen video. The pointer toggle key flips between D-pad mode and the pointer (`__tvNav.setActive`). A resumed tile from an older build gets D-pad mode via `onNewIntent`. Test it with a mock page plus Playwright (`addInitScript` the file).
  - D-pad mode treats a playing `<video>` covering >50% of the viewport as the player view: the highlight is hidden and arrow keys pass through to the site's player.
  - **Codec steering** (`codecs: "h264"`, intent extra `codecs`): `assets/browser/codec-h264.js` is injected into every frame at document start. It makes `MediaSource.isTypeSupported`, `canPlayType`, `mediaCapabilities.decodingInfo` and EME video capabilities reject VP9/AV1/HEVC/Dolby Vision, so adaptive players pick H.264. An A/B test on the box showed Hotstar is **smooth with H.264 and choppy without it**, so the Hotstar and Prime tiles use `codecs: "h264"`. Jellyfin doesn't (it would make the server transcode), so add it there only if Jellyfin web playback stutters.
  - `setOffscreenPreRaster` is deliberately **off**: it added per-frame GPU work during video.
  - In cursor mode, `CursorView` draws the pointer and D-pad presses move it. OK sends a synthesised touch down/up at the pointer position, and pushing against an edge scrolls the page.
  - Menu opens the URL bar. The Info, Guide or red key toggles cursor mode.
  - Intent extras `url` / `ua` (`tv` | `linux` | `desktop` | `default`) / `cursor` choose the behaviour. youtube.com/tv needs `ua: "tv"` and `cursor: false`.
  - `linux` / `desktop` go through `DesktopSpoof`. It sets the UA string, overrides the Sec-CH-UA client hints (`WebSettingsCompat.setUserAgentMetadata`, where supported), and injects a document-start script (`WebViewCompat.addDocumentStartJavaScript`) that overrides `navigator.platform`, `maxTouchPoints` and `userAgentData`. On WebViews without document-start support it falls back to `onPageStarted` injection. The Chrome version in the spoof matches Mulch (131).
  - It also injects `EME_ROBUSTNESS_SHIM`. The box's WebView grants `com.widevine.alpha` only with **no** robustness (Shaka support page: `videoRobustnessLevels: []`), which made Netflix fail with E100/1044. The shim retries refused Widevine requests without `robustness` and echoes the requested robustness from `getConfiguration()`. Licence-server acceptance is outside our control. It's on by default. A tile or panel item can set `emeShim: false` (intent extra `emeShim`). An A/B test showed that Netflix fails at playback with M7121-1957-205064 **with or without** the shim once Widevine is provisioned, so the shim isn't the cause.
  - `DrmInfoActivity` (exported) reports Widevine/PlayReady level and provisioning, and runs Widevine provisioning (Google's provisioning server) when the device isn't provisioned. Open it with `adb shell am start -n com.custom.tvlauncher/.DrmInfoActivity`, then `adb logcat -d -s DrmInfo`.
  - `WebView.setWebContentsDebuggingEnabled(true)` is on in `BrowserActivity`, so pages can be inspected from a laptop at `chrome://inspect` over ADB.
  - This is the only `androidx` dependency (`androidx.webkit`). `android.useAndroidX=true`.
- **Package visibility:** apps are discovered through the `<queries>` entries for MAIN+LAUNCHER and MAIN+LEANBACK_LAUNCHER in the manifest, not `QUERY_ALL_PACKAGES`.

### Constraints
- **Jellyfin** tile: `org.jellyfin.androidtv`, then `org.jellyfin.mobile`, then the owner's server web UI at `https://mirage.nisdis.com` (no DRM).
- **Netflix, Prime Video and JioHotstar prefer their native apps** when installed. The owner has disabled the Play Store, so their tiles fall back to the website (`webExperimental: true`, desktop UA, cursor on). Widevine in a WebView is likely to be refused or limited to SD, so the web path is best effort. The real fix is sideloading the official APKs (Aurora Store / signature-verified APKs).
- Hidden apps live in WebView `localStorage` (`hiddenApps`), and every storage access is wrapped in try/catch.
- **The box's fallback WebView is Chrome 83.** (Mulch 131 is currently active, but the stock 83 stays installed underneath.) All home-page HTML/CSS/JS must run on it: ES2017-safe JS (no optional chaining or `??`), no flexbox `gap` (needs 84) and no `inset` (needs 87). Spacing is done with margins. `minSdk 21`.

### tools/ (ADB debloat)
- `debloat.sh <ip>` only dumps the package list and the device properties.
- `debloat.sh <ip> --apply` runs `pm disable-user --user 0` on each entry in `bloat.txt` and logs it to `disabled.log`. `restore.sh <ip>` re-enables everything in that log.
- Disable only, never uninstall. The `PROTECTED` list (systemui, settings, IMEs, GMS, WebView, this launcher) must stay intact.
- Disable the stock launcher only after this launcher has been confirmed working.

## Device facts (verified via adb)
- `ro.board.platform` = `s4` (S905W2: Cortex-A35, Mali-G31). The box's printed specs (A53 / Mali-450 / "Android 13") are wrong.
- 32-bit Android userspace only: `ro.product.cpu.abilist` = `armeabi-v7a,armeabi`. Any bundled native code (e.g. GeckoView) must be armeabi-v7a.
- WebView providers accepted by the box: `com.android.webview` (stock, 83.0.4103.120), `org.bromite.webview`, `us.spotco.mulch_wv`. Google's `com.google.android.webview` is not accepted. Active: Mulch 131.0.6778.200, which is discontinued, so GeckoView in `BrowserActivity` is the route to a maintained browser engine.
- Android 11 (build RD2A.211001.002). The Widevine, PlayReady and ClearKey DRM HAL 1.3 services are running. In the WebView, EME exposes Widevine (cenc, cbcs) with no robustness levels and no PlayReady. Browser codecs: H.264, HEVC (incl. HDR10), VP9, AV1. No AC-3/E-AC-3.
- Widevine: L3, CDM 16.0.0, OEMCrypto 15, systemId 8158, HDCP Unprotected. It was not provisioned at first, but **is provisioned now** (`openSession` OK at SW_SECURE_CRYPTO / L3). PlayReady reports SL3000 but `openSession` fails. ClearKey works. Expect SD at best for Netflix and Prime.
- **JioHotstar works on the website** (`ua: linux` + EME shim): trailers and DRM-protected movies play, and playback is smooth with `codecs: "h264"`. It was choppy with the site's default VP9/AV1/HEVC streams. The site loads slowly the first time and can briefly show an ad-blocker message while loading. That's not DNS: the ad domains resolve and Private DNS is off. Its tile has no `webExperimental` flag.
- **Netflix doesn't work on this box.** The website fails at playback with M7121-1957-205064 (with or without the EME shim), and the official app shows "not compatible with your device (-13)". The likely cause is that Netflix blocks this generic Widevine identity (systemId 8158). Don't spend more effort on Netflix workarounds.
- MemTotal 3,840,880 kB; `mmcblk0` = 30,535,680 1K-blocks.
- For alternative OSes, CoreELEC "Amlogic-ne" with the S905W2 4 GB dtb is the viable route, booted from USB, which works more reliably on S905W2 boxes than SD. Armbian and standard Linux kernels have no usable S905W2 support (headless only, no HDMI).
- Never install anything to eMMC without a `dd` backup of `mmcblk0`, `mmcblk0boot0` and `mmcblk0boot1`.
