# Laptop setup: Movie Shelf on the TV

Two parts. **Part A is for you (the human).** **Part B is for Claude on the laptop.** Paste Part B into Claude as your first message.

---

## Part A — For you (the human)

### What you need
- The laptop, on the **same Wi-Fi as the TV**.
- The **USB stick** with `MovieShelfTV-0.5.1.apk` on it.
- Your **movies**, on the laptop or on a drive plugged into it.
- The TV remote.

### Step 1 — Install Claude Code on the laptop
1. Press the **Windows key**, type `powershell`, press **Enter**.
2. Paste this (right-click pastes) and press **Enter**:
   ```
   irm https://claude.ai/install.ps1 | iex
   ```
3. Close PowerShell. Open it again.

### Step 2 — Get the project and start Claude
Paste these one at a time, pressing **Enter** after each:
```
winget install Git.Git
```
Close and reopen PowerShell, then:
```
cd $HOME
git clone https://github.com/Peter-206/Movie-Viewer.git
cd Movie-Viewer
git checkout tv-install-guide
claude
```
Log in when it asks.

### Step 3 — Plug in the USB stick

### Step 4 — Paste Part B (below) into Claude
Copy everything inside the box in Part B and paste it as your first message.

### Step 5 — What Claude will ask you to do on the TV
- **Developer options:** Settings → System → About → press **Android TV OS build** 7 times. Then Back → **Developer options**.
- **Wireless debugging:** turn it on, open it, and choose **Pair device with pairing code**.
- **Read Claude the numbers** from that box: the **6-digit code** and the **IP:port**. Leave the box open.
- Then read Claude the **IP:port on the main Wireless debugging screen** (it's a different port).
- If the TV asks **"Allow debugging?"**, tick **Always allow** and press **OK**.

### Step 6 — Add the laptop on the TV
When Claude says sharing is on, it will tell you the **address**, **pairing code**, and the password you chose. On the TV:
1. Open **Movie Shelf** (Apps → See all apps if it's hidden).
2. Go to **Sources** → **Add server**.
3. Type the address, pairing code, and password with the remote. Press **OK**.

You're done. 🍿 Leave the host window open on the laptop while you watch.

---

## Part B — For Claude on the laptop (paste this)

```
You are helping me install an Android TV app on my Google TV and set up this laptop
as the movie server. I'm not technical and I've had a few drinks, so go one step at a
time, tell me exactly what to press, and do every PC-side command yourself.

CONTEXT
- This repo is Movie Shelf. The TV app is an APK on my USB stick named
  MovieShelfTV-0.5.1.apk (it is NOT in this repo). It's a signed release build.
- The TV app streams from "Movie Shelf Host", a Windows app from this repo's release
  v0.5.1-alpha (asset MovieShelf-win64.zip, it contains MovieShelfHost.exe and
  MovieShelfViewer.exe):
  https://github.com/Peter-206/Movie-Viewer/releases/tag/v0.5.1-alpha
- The laptop and TV are on the same home Wi-Fi. The host serves HTTPS on port 8443.
- Read INSTALL-ON-TV.md in this repo; it's the human guide for the same process.
- The TV app's source is not in this repo. Don't try to rebuild the APK.

DO THIS, IN ORDER
1. Find the USB drive and copy MovieShelfTV-0.5.1.apk to a folder under my home dir,
   for example $HOME\MovieShelf\. Tell me if you can't find it.
2. Make sure adb exists. If not: winget install Google.PlatformTools (or download
   Android SDK platform-tools from developer.android.com and unzip to $HOME\MovieShelf\).
   Use the full path to adb.exe if it isn't on PATH.
3. Connect to the TV over Wireless debugging:
   - Ask me to open Settings > System > Developer options > Wireless debugging >
     Pair device with pairing code, and to read you the 6-digit code and IP:port.
   - Run: adb pair <IP:port> <code>   -> expect "Successfully paired".
   - Ask me for the IP:port on the MAIN Wireless debugging screen (different port).
   - Run: adb connect <IP:port>   -> expect "connected to".
   - If "unauthorized" or "failed": tell me to look for an "Allow debugging?" popup
     on the TV, press OK, then retry. Also try "adb mdns services" to discover it.
   - If the TV has no Wireless debugging, fall back to: adb connect <TV IPv4>:5555.
     The TV's IPv4 is in Settings > Network & Internet > (Wi-Fi) - it starts with
     192.168. or 10. Ignore the long IPv6 addresses.
4. Install: adb install -r "<path>\MovieShelfTV-0.5.1.apk"  -> expect "Success".
   Then: adb shell monkey -p com.movieshelf.tv -c android.intent.category.LAUNCHER 1
   to open it on the TV.
5. Set up the host on this laptop:
   - Download MovieShelf-win64.zip from the release above (gh release download, or
     Invoke-WebRequest), extract it to $HOME\MovieShelf\app\, keep the folder together.
   - Launch MovieShelfHost.exe for me.
   - Walk me through the window: Choose folder (my movies folder), "This PC's
     address" = the 192.168.x / 10.x one (NOT 127.0.0.1), a password of 12+ chars
     that I choose, then Start sharing. If Windows Firewall asks, allow on Private.
   - Make sure the Wi-Fi network profile is Private, not Public
     (Get-NetConnectionProfile). If it's Public, ask me before changing it.
6. Tell me the Address and Pairing code the host window shows, and walk me through
   Sources > Add server on the TV with the remote.

RULES
- Don't print, save, or log my password. Don't put my IPs, movie names, or folder
  paths into any file, commit, or anything sent online.
- Don't commit or push anything to git.
- Movie folders work best as one folder per movie with the video file plus an optional
  cover.jpg. Supported: MP4, M4V, MKV, WebM. The host keeps a movies.db in the shared
  folder; leave it alone.
- After it works, tell me I can turn Wireless debugging and USB debugging off on the
  TV; the app stays installed.
- If something fails, show me the exact error in one line and what you'll try next.
```
