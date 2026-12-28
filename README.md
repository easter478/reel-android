# Reel IPTV — video and IPTV player for Android phones and Android TV

Reel is a modern video player for Android. It uses libVLC, so it plays almost any codec or container: 4K HDR, AV1, HEVC 10-bit, TrueHD/DTS tracks, and the subtitle formats you'd expect. It can stream straight from your NAS or PC over SMB, NFS, WebDAV or DLNA, and it opens M3U playlists (IPTV lists too) with groups, logos, search and a TV guide.

Since 1.6.0 it also runs on **Android TV, Google TV and Fire TV**, and the remote does everything. Since 1.7.0 you can also use your **phone as a remote**: scan a QR code on the TV to add playlists and pick channels from your phone's browser. Since 1.7.4 the TV version is IPTV only, with three live TV layouts and logo Favourites. Since 1.7.5 the selected item is a clear spotlight, Favourites has its own TV guide, and the app updates itself from this GitHub page. Since 1.7.6 it can check whether your IPTV account and channels work, and keeps a log that marks failures. Since 1.7.7 it shows which video and audio formats your device supports, and says plainly why a channel won't play. Since 1.7.8 you can sign in with your IPTV provider's server, user name and password, right in the app. Since 1.8.0 a saved server shows all its videos with thumbnails, any network folder can be saved with a long press, and playlists can be backed up as an M3U file.

Reel comes with no channels or content. It plays your own files, shares and playlists.

<p>
  <img src="docs/screenshots/tv-favourites.png" width="49%" alt="Favourites on a TV: channel logos, the mini player and the TV guide">
  <img src="docs/screenshots/tv-live-split.png" width="49%" alt="Live TV, Split guide layout: channel list, mini player and guide">
</p>
<p>
  <img src="docs/screenshots/tv-live-grid.png" width="49%" alt="Live TV, Logo grid layout: categories, channel logos, mini player and guide">
  <img src="docs/screenshots/tv-live-timeline.png" width="49%" alt="Live TV, Guide timeline layout: programme details and a TV guide grid">
</p>
<p>
  <img src="docs/screenshots/tv-player.png" width="49%" alt="The player on a TV, with a button selected">
  <img src="docs/screenshots/tv-updates.png" width="49%" alt="Settings, About: check for updates from GitHub">
</p>

## Features

- **Library**: every video on the device, grouped by folder, with moving thumbnails and five layouts.
- **Network**: SMB (Windows shares, most NAS boxes), NFS, WebDAV and DLNA servers (Plex, Jellyfin, Kodi, Windows Media). Logins are encrypted with the Android Keystore. A saved server opens on all its videos with a thumbnail each, with the same sorting, search and layouts as Home, and the Network tab lists the videos of all your servers together. Reel looks in the address you saved, its folders and their subfolders; anything deeper is under **Folders**. **Long-press any folder or computer → Add to saved servers** to save it with the login you opened it with; its videos then show up by themselves.
- **Playlists**: sign in with an IPTV login (server, user name, password), or add an M3U/M3U8 link or file once. Reel keeps an encrypted copy, with groups, logos, search, favourites, a TV guide (XMLTV) and a preview player above the list.
- **Player**: subtitles (sidecar files and embedded tracks), audio track choice, speed, zoom and aspect, sleep timer, resume where you left off, play the next episode, picture-in-picture and background play on phones.
- **Phone gestures**: brightness and volume on the sides, swipe to seek, double-tap to skip, pinch to fill the screen.
- **Light and Dark themes** with frosted surfaces.

<p>
  <img src="docs/screenshots/network-videos.png" width="24%" alt="A saved server on a phone: every video with a thumbnail, length and resolution">
</p>

## Sign in with an IPTV login

If your provider gave you a server address, a user name and a password (often called an Xtream login):

1. Open **Playlists** and tap **+**, then choose **IPTV login**. With no playlists yet, there's an **IPTV login** button on the page.
2. Type the **server** (like `http://example.com:8080`; `http://` can be left out), **user name** and **password**. You can also paste a whole IPTV link into Server, and Reel takes the login out of it.
3. Choose **Sign in**. Reel checks the login first and says plainly if it's refused, if the account has ended, or if the server can't be reached. Then it opens your channels, films and shows.

The login is encrypted with the Android Keystore. **Update** in the playlist's menu fetches the list again with the same login, and **Back up M3U file** saves the list as a normal `.m3u` file (keep it private: IPTV links usually have the login in them). Some providers switch off the full playlist download; Reel then reads the live channels and films from the service directly, and TV shows aren't included.

<p>
  <img src="docs/screenshots/tv-iptv-login.png" width="49%" alt="Add a playlist on a TV: server, user name and password">
</p>

## Phone remote (QR code)

Typing a long playlist link or an IPTV login with a TV remote is slow. Instead:

1. On the TV, open **Playlists → phone button** (or **Settings → Control from your phone**). A QR code appears.
2. Scan it with your phone's camera. The phone needs to be on the same Wi-Fi as the TV. It opens a page in the phone's browser; no app needed.
3. On that page you can:
   - **Add** a playlist: paste an M3U link, enter an Xtream-style IPTV login (server, user name, password), or send an .m3u file from the phone.
   - **Browse** Live TV, Movies and Series (shows → episodes) by category, with search, and tap one to play it on the TV.
   - **Control** what's playing: play/pause, skip ±10 s, drag the seek bar, next/previous channel, stop, and the TV's volume.

The QR code holds a private pairing key, so only phones that scanned it can use the page. **New code** on the TV unpairs every phone. You can turn the phone remote off on the same screen. It's on by default on TVs, and off on phones and tablets until you open the QR screen. Reel needs to be open on the TV to start playback (Android doesn't let apps open a player from the background).

<p>
  <img src="docs/screenshots/tv-phone-remote.png" width="49%" alt="The QR code on the TV">
</p>
<p>
  <img src="docs/screenshots/phone-remote.jpg" width="24%" alt="Phone page: remote controls">
  <img src="docs/screenshots/phone-channels.jpg" width="24%" alt="Phone page: pick a channel">
  <img src="docs/screenshots/phone-add.jpg" width="24%" alt="Phone page: add a playlist">
</p>

## On a TV: IPTV only

On Android TV and Fire TV the app shows just three tabs: **Favourites**, **Playlists** and **Settings** (only IPTV and playback settings; no folders, network shares or swipe gestures).

- **Live TV** has three layouts. Pick one in **Settings → Live TV → Layout**:
  - **Split guide**: channel list on the left, the mini player top-right, the TV guide (now, next, later) bottom-right.
  - **Logo grid**: categories down the left, big channel logos in the middle, mini player and guide on the right.
  - **Guide timeline**: programme details and mini player on top, a two-hour TV guide grid below.
- The mini player follows the channel you select after a short pause. **OK** opens that channel full screen straight away (same stream, no reload). **Back** returns to the list on the same channel.
- **Hold OK** on a channel to add it to (or remove it from) **Favourites**, which shows each channel's logo. OK on a favourite plays it; Up/Down in the player then flips through your favourites.
- Turn the mini player off with **Settings → Live TV → Preview while browsing** if your IPTV service allows only one connection.
- **Favourites** has its own mini player and TV guide for the selected channel, plus a "Coming up on your favourites" strip.
- The selected item is easy to spot from the sofa: it turns solid white with dark text (dark with white text in the Light theme). TVs start in the Dark theme, and the Adult 18+ tab is off until you turn it on in Settings.

<p>
  <img src="docs/screenshots/tv-launcher.png" width="49%" alt="Reel IPTV in the Android TV apps row">
  <img src="docs/screenshots/tv-settings.png" width="49%" alt="TV Settings with the Layout row selected">
</p>

### Check validity, codecs and logs

- **Settings → Problems → Check playlists** (or **Check validity** in a playlist's menu) asks each playlist's IPTV server about the account: active or expired, the expiry date, connections in use and allowed, and whether it's a trial. It also checks that the link answers, tests a few channels, and counts how many channels have TV guide information. Green means fine, amber works with a warning, red is a failure.
- **Settings → Problems → Codecs on this device** lists every common video format with what the device can do: green = decoded by the video chip (with 4K and 10-bit/HDR where supported), amber = only Reel's own software decoders (fine for HD, may stutter in 4K on TV boxes), red = not supported. It also shows the HDR formats the screen accepts and whether your soundbar or receiver takes Dolby Digital, Atmos, TrueHD and DTS untouched over HDMI.
- **When something won't play**, Reel asks the server why and says so in plain words: refused by the server (401/403: subscription ended, login refused, or another device using the only connection), channel not found (404), too many connections, a server problem, or no answer. If the video arrives but the device can't decode it, the message names the format and points to the codecs list.
- **Settings → Problems → Logs** shows what Reel did, newest first: playlists added and updated, TV guide downloads, channels opened, reconnects, updates and crashes. Failures are marked red and warnings amber, with a count at the top. The log stays on the device; links show only the server, and logins are never written.

### Updates

**Settings → About → Check for updates** looks at the newest release on this GitHub page, downloads its APK and hands it to Android's installer, which asks you to confirm. Your playlists, favourites and settings stay. The first time, Android asks you to allow Reel IPTV to install apps (on Fire TV: Settings → My Fire TV → Developer options → Install unknown apps). Turn on **Tell me when there's a new version** to have it check once a day.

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
| Live TV list | OK / hold OK | Full screen / add to Favourites |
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

The APK holds both 64-bit (arm64-v8a) and 32-bit (armeabi-v7a) code, so it installs on older TVs and Fire TV sticks too. Android 9 or newer is needed, so Fire OS 7 devices (Fire TV Cube, Fire TV Stick 4K) work too.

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

Reel has no accounts, ads or analytics. Server logins and playlists stay on your device, encrypted with the Android Keystore. Reel only talks to the servers and playlist links you add, and to GitHub when you check for updates (only the public release list is read). The phone remote page is only reachable on your own network and only with the pairing key from the QR code; links and logins you type there go straight to the TV, which stores them encrypted.
