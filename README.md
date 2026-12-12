# Reel — video player for Android phones and Android TV

Reel is a modern video player for Android. It uses libVLC, so it plays almost any codec or container: 4K HDR, AV1, HEVC 10-bit, TrueHD/DTS tracks, and the subtitle formats you'd expect. It can stream straight from your NAS or PC over SMB, NFS, WebDAV or DLNA, and it opens M3U playlists (IPTV lists too) with groups, logos, search and a TV guide.

Since 1.6.0 it also runs on **Android TV, Google TV and Fire TV**, and the remote does everything. Since 1.7.0 you can also use your **phone as a remote**: scan a QR code on the TV to add playlists and pick channels from your phone's browser.

Reel comes with no channels or content. It plays your own files, shares and playlists.

<p>
  <img src="docs/screenshots/tv-launcher.png" width="49%" alt="Reel in the Android TV apps row">
  <img src="docs/screenshots/tv-player.png" width="49%" alt="The player on a TV, with Play/Pause selected">
</p>
<p>
  <img src="docs/screenshots/tv-menu.png" width="49%" alt="The More panel opened with the remote's menu key">
  <img src="docs/screenshots/tv-addserver.png" width="49%" alt="Adding a network share on a TV">
</p>

## Features

- **Library**: every video on the device, grouped by folder, with moving thumbnails and five layouts.
- **Network**: SMB (Windows shares, most NAS boxes), NFS, WebDAV and DLNA servers (Plex, Jellyfin, Kodi, Windows Media). Logins are encrypted with the Android Keystore.
- **Playlists**: add an M3U/M3U8 link or file once. Reel keeps an encrypted copy, with groups, logos, search, favourites, a TV guide (XMLTV) and a preview player above the list.
- **Player**: subtitles (sidecar files and embedded tracks), audio track choice, speed, zoom and aspect, sleep timer, resume where you left off, play the next episode, picture-in-picture and background play on phones.
- **Phone gestures**: brightness and volume on the sides, swipe to seek, double-tap to skip, pinch to fill the screen.
- **Light and Dark themes** with frosted surfaces.

## Phone remote (QR code)

Typing a long playlist link or an IPTV login with a TV remote is slow. Instead:

1. On the TV, open **Playlists → phone button** (or **Settings → Control from your phone**). A QR code appears.
2. Scan it with your phone's camera. The phone needs to be on the same Wi-Fi as the TV. It opens a page in the phone's browser; no app needed.
3. On that page you can:
   - **Add** a playlist: paste an M3U link, enter an Xtream-style IPTV login (server, user name, password), or send an .m3u file from the phone.
   - **Browse** Live TV, Movies and Series (shows → episodes) by category, with search, and tap one to play it on the TV.
   - **Control** what's playing: play/pause, skip ±10 s, drag the seek bar, next/previous channel, stop, and the TV's volume.

The QR code holds a private pairing key, so only phones that scanned it can use the page. **New code** on the TV unpairs every phone. You can turn the phone remote off on the same screen. It's on by default on TVs, and off on phones and tablets until you open the QR screen. Reel needs to be open on the TV to start playback (Android doesn't let apps open a player from the background).

## Using it with a TV remote

| Where | Key | What it does |
|---|---|---|
| Everywhere | D-pad | Moves the selection (the selected item glows) |
| Everywhere | OK | Opens or presses the selected item |
| Everywhere | Back | Goes back one step |
| Text boxes | OK | Opens the on-screen keyboard (moving past a box doesn't) |
| Player, controls hidden | Left / Right | Skips back / forward (hold to go faster) |
| Player, controls hidden | Up / Down | Next / previous channel on live TV; otherwise shows the controls |
| Player, controls hidden | OK | Shows the controls, with Play/Pause selected |
| Player, seek bar selected | Left / Right | Moves through the film |
| Player | Back | Hides the controls, then closes the player |
| Player | Play/Pause, Fast-forward, Rewind, Next, Previous | Do what they say |
| Player | Channel up / down | Next / previous channel |
| Player | Menu | Opens the More panel (speed, zoom, sleep timer, file info) |
| Player | Captions / Subtitles | Opens the subtitles panel |
| Playlist preview | OK on a film | Starts the preview. OK again on Full screen fills the screen without restarting the video |

## Install

Download `Reel-<version>.apk` from the [Releases](../../releases) page.

### Phone or tablet

1. Open the downloaded APK.
2. If Android asks, allow your browser or file manager to install unknown apps.
3. Tap **Install**.

### Android TV / Google TV

1. On the TV, go to **Settings → Device preferences → Security & restrictions** (on Google TV: **Settings → System → About**, press **Android TV OS build** 7 times to turn on Developer options, then **Settings → Apps → Security & restrictions**) and allow **Unknown sources** for the app you'll install with.
2. Get the APK onto the TV. The easiest ways are the **Downloader** app (type the APK's download link) or **Send files to TV** from a phone. A USB stick with a file manager also works.
3. Open the APK on the TV and choose **Install**. Reel shows up in your apps row.

### Fire TV (Stick, Cube, Fire TV TVs)

1. Install **Downloader** from the Amazon Appstore.
2. Go to **Settings → My Fire TV → Developer options → Install unknown apps** and turn it on for Downloader. (No Developer options? Go to **Settings → My Fire TV → About** and press the device name 7 times.)
3. In Downloader, enter the APK's download link from the Releases page and install it.

### With adb (any device)

```bash
adb install -r Reel-1.7.0.apk
```

The APK holds both 64-bit (arm64-v8a) and 32-bit (armeabi-v7a) code, so it installs on older TVs and Fire TV sticks too. Android 10 or newer is needed.

## Build it yourself

Needs JDK 21 and the Android SDK (compileSdk 37).

```bash
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. Without the project's own signing key (not in this repository), builds are signed with the standard Android debug key. That's fine for trying it out, but it can't update a copy installed from the Releases page. To sign with your own key, put a keystore at `signing/reel.keystore` (alias `reel`) and provide its passwords as `REEL_STORE_PASSWORD` and `REEL_KEY_PASSWORD`.

## Technologies

- Kotlin and Jetpack Compose (Material 3), Android Gradle Plugin 9.
- **libVLC 3.7** for playback. It bundles FFmpeg, dav1d, libsmb2, libnfs and libupnp, which cover the codecs, SMB/NFS and DLNA.
- OkHttp (WebDAV listing, playlists), Coil (channel logos), Haze (frosted tab bar), androidx.media (media session and notification).
- Android Keystore AES-256-GCM for saved logins and playlist copies.
- TV support: Compose focus groups, a custom focus indication, key handling for remote and media keys, and a leanback banner.
- Phone remote: a small built-in HTTP server (plain Kotlin sockets) serving one web page and a JSON API, guarded by a pairing key; QR codes by ZXing.

## Privacy

Reel has no accounts, ads or analytics. Server logins and playlists stay on your device, encrypted with the Android Keystore. Reel only talks to the servers and playlist links you add. The phone remote page is only reachable on your own network and only with the pairing key from the QR code; links and logins you type there go straight to the TV, which stores them encrypted.
