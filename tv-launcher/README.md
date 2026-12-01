# TV Launcher

A replacement home screen for generic Android TV boxes. The native app is a thin shell;
**the whole UI is plain HTML/CSS/JS in `app/src/main/assets/home/`**, so you restyle it like a web page.

| Tile | What happens |
|---|---|
| Netflix | Opens the native Netflix app (`com.netflix.ninja` / `com.netflix.mediaclient`). Offers the Play Store if it's missing. |
| Prime Video | Opens the native Prime Video app if installed, otherwise the website (Linux desktop mode). |
| JioHotstar | Opens the JioHotstar TV or phone app if installed, otherwise hotstar.com (Linux desktop mode). |
| Jellyfin | Opens the Jellyfin Android TV app if installed, otherwise the server's web UI at `mirage.nisdis.com`. |
| YouTube | SmartTube → official YouTube TV → `youtube.com/tv` in the built‑in browser with a TV user agent. |
| Browser | Built‑in browser. D‑pad moves a mouse pointer, OK clicks, pushing against an edge scrolls, **Menu** opens the address bar, **Back** goes back. |
| Apps | Opens the Apps panel: **Settings**, **DRM check**, then every other installed app. **Menu** on an app lets you hide it, open App info, or show hidden apps. **Back** closes the panel. |

### Why Netflix/Prime aren't "web UIs"
Their streams are Widevine‑DRM protected. Netflix refuses to play in an Android WebView, and Prime in a
WebView is blocked or low‑resolution. Only the native apps can play them, so the launcher opens those apps.

## Customise
* `assets/home/config.js`: tiles, colours, package names, fallback URLs, hidden apps.
* `assets/home/style.css`: the look.
* `assets/home/index.html`: open it in a desktop browser to preview (a mock replaces the native bridge; arrow keys navigate).

## Build
The `.github/workflows/tv-launcher.yml` workflow builds `app-release.apk` on every push to `tv-launcher/**`
(see **Actions → TV launcher APK → Artifacts**). Locally: install Android Studio, open `tv-launcher/`, then Build → APK.

## Signing (one-time setup, so updates install in place)
Android only accepts an update signed with the same key as the installed app. Create a key once
on your own computer and store it as GitHub secrets (it never goes in the repo):

```sh
keytool -genkeypair -keystore sideload.jks -storetype PKCS12 -alias tvlauncher \
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=TV Launcher"
openssl base64 -A -in sideload.jks -out sideload.b64   # one line, works on macOS and Linux
```
In GitHub: **Settings → Secrets and variables → Actions → New repository secret**:
* `TV_KEYSTORE_B64`: the contents of `sideload.b64`
* `TV_KEYSTORE_PASSWORD`: the password you typed for keytool

Keep `sideload.jks` safe. If it's lost, the next install needs `adb uninstall com.custom.tvlauncher` first.
Without the secrets, CI still builds, but with a throwaway key per run.

## Install on the box
1. On the box: Settings → Device Preferences → About → click **Build** 7×. Then turn on Developer options → **USB debugging** (and **Network debugging** if listed).
2. On a PC on the same Wi‑Fi:
   ```sh
   adb connect <box-ip>:5555        # accept the prompt on the TV
   adb install -r app-release.apk
   ```
3. Press **Home** on the remote and choose **Home** → **Always**.
   If no chooser appears, check that the launcher works by opening it from the app list, then disable the stock launcher (next section).

## Debloat (reversible)
```sh
cd tools
./debloat.sh <box-ip>            # dumps packages-*.txt, changes nothing
# copy the packages you want gone into bloat.txt
./debloat.sh <box-ip> --apply    # pm disable-user each one (protected core packages are skipped)
./restore.sh <box-ip>            # undo everything
```
Disable the stock launcher **last**, after this launcher works. If something goes wrong:
`adb shell pm enable <package>`.

## Limits
* Disabling apps can't remove anything built into the firmware's system image. If the box shipped with malware in the firmware, debloating doesn't fix that.
* On uncertified boxes, Netflix/Prime may not appear in the Play Store, or may play in SD only (Widevine L3). The launcher can't change that.
