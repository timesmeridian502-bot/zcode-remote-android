# ZCode Remote for Android

Wraps the ZCode desktop app's "Mobile Remote Control" web page in a lightweight native Android shell.
Scan the QR code on the desktop to open the current workspace on your phone—no more hunting for the browser tab.

> Unofficial project. ZCode desktop, the web remote-control service, and their names and logos belong to their respective owners.
> This repository provides only a viewer shell and does not modify, proxy, or bypass the official login and pairing flow.

## What problem it solves

ZCode desktop's remote control is essentially a web page (`zcode.z.ai/remote/v4`). Opening it in a mobile browser has a few practical annoyances:

- Switch away for a while and the tab gets reclaimed by the system; coming back means reloading the whole page
- The address bar and browser toolbars eat up screen space
- Every time you have to dig the link out of your chat history

This app does very little: a persistent WebView, full-screen display, remembering the most recent remote link, and scanning the desktop QR code directly.

## Features

- **Scan to connect**: use the system camera to scan the QR code in the desktop's "Mobile Remote Control" panel
- **Paste link**: manually paste the address from "Copy Link" on the desktop
- **Share to open**: share a remote link from WeChat / QQ to this app to open it directly
- **Persistent session**: WebView uses its own data directory; login state, web cache and cookies are kept
- **Session restore**: restores the last page and navigation state after the system reclaims the app; a rebuilt renderer returns to the current connection
- **Switch-back diagnostics**: view the last 20 local foreground/background and recreation events from the menu to tell "app reload" apart from "in-page reconnect"
- **Offline fallback**: shows a retry screen on network errors with one-tap reconnect
- **Keep screen on**: keeps the screen awake so long-running tasks don't drop when the screen locks

## Requirements

- Android 8.0 (API 26) or later
- ZCode desktop logged in with remote control enabled under "Mobile Remote Control"
- The phone and computer are logged into the same account

## Installation

1. Download the latest `ZCode-remote-vX.Y.apk` from [Releases](../../releases)
2. Install it on your phone. First-time installs require allowing "Install unknown apps" for your file manager / browser
3. The APK is self-signed, not distributed via an app store

## Usage

1. Open ZCode on your computer → "Mobile Remote Control"
2. If you connected with a browser before, click "Stop" first, otherwise the same remote connection stays occupied
3. Open the app on your phone → tap "扫码" (Scan) in the top-right corner → aim at the QR code on the computer
4. If the camera is unavailable, tap "粘贴链接" (Paste Link) and paste what "Copy Link" on the computer gave you

## About latency

This shell does **not** reduce network round-trip latency. The connection still goes through ZCode's official relay:

- What it saves is the overhead of "browser tab reclaimed → page reload" and "hunting for the link manually"
- Real network latency depends on the link quality between your phone and the relay server
- If your phone has a VPN / accelerator on, turn it off first; detours are usually much slower than a direct connection

## Building from source

No Gradle required—just the Android SDK command-line tools:

```bat
set ANDROID_SDK_ROOT=C:\path\to\android-sdk
set JAVA_HOME=C:\path\to\jdk-17
build.bat
```

Dependencies:

- JDK 17
- Android SDK Platform 34
- Android SDK Build-Tools 34.0.0

The output is `build\ZCode-remote.apk`.

The first build auto-generates `keystore\zcode.keystore` (demo password, see `build.bat`).
**For a real distribution, use your own key and remove the password from the script**—that keystore exists only so the build works out of the box.

## Link validation

`RemoteLink.java` accepts an address only if all of the following hold:

- Scheme is `https`, host is exactly `zcode.z.ai`, no userinfo, default port 443
- Path is exactly `/remote/v4` or `/remote/v3` (trailing slash allowed)
- The query contains exactly one non-empty `sid` parameter

It **does not validate** parameters like `hash` or `t`—that is the job of the server and the official web page.
Earlier versions required these parameters and wrongly rejected official QR codes; that has been fixed.

`tests/RemoteLinkTest.java` covers real v4 links, missing or duplicated `sid`, spoofed domains, bad ports, and more; it runs directly with a JDK.

## Project layout

```
AndroidManifest.xml          Manifest: permissions, launcher, link & share entry points
assets/scan.html             Local scanner page (camera preview + decode loop)
assets/jsqr.js               jsQR 1.4.0, Apache-2.0
src/.../MainActivity.java    WebView shell, menu, permissions, error retry
src/.../RemoteLink.java      Remote link validation
tests/RemoteLinkTest.java    Validation regression tests
res/                         Icons and theme
tools/IconGen.java           Icon asset generator
build.bat                    aapt2 + javac + d8 + apksigner build
```

## Privacy

- The app collects and uploads nothing; no analytics SDK
- Remote links and login credentials stay in the app's private directory on the device
- Camera permission is requested only when you scan and granted only to the local scanner page, never to the remote web page
- Cleartext traffic is disabled; TLS certificate errors are never bypassed

## License

Code in this repository is MIT-licensed, see [LICENSE](LICENSE).
Third-party components are listed in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
