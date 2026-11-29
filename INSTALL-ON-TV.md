# Install Movie Shelf on Android TV / Google TV

Movie Shelf TV plays movies shared from your Windows PCs. You need:

- An Android TV or Google TV and its remote
- A Windows 10 or 11 PC with your movies, on the **same Wi-Fi** as the TV
- About 10 minutes

There are two parts: install the app on the TV, then share movies from the PC.

---

## Part 1: Install the app on the TV

### 1. Install Downloader
On the TV, open the **Google Play Store**, search for **Downloader**, and install **Downloader by AFTVnews**.

### 2. Let Downloader install apps
- **Google TV:** Settings > Apps > Downloader > **Privacy** (or **Security**) > turn on **Install unknown apps**
- **Other Android TVs:** Settings > Apps > **Security & restrictions** > **Unknown sources** > turn on **Downloader**

### 3. Download and install Movie Shelf
1. Open **Downloader**. Allow it to access files if it asks.
2. In the address box, type the link for the latest version:

   ```
   https://github.com/Peter-206/Movie-Viewer/releases/download/v0.5.3-alpha/MovieShelfTV-0.5.3.apk
   ```

   You can find links for newer versions on the [Releases](https://github.com/Peter-206/Movie-Viewer/releases) page.
3. Press **Go**. When the download finishes, choose **Install**, then **Done**.
4. Downloader may offer to delete the downloaded file. Say yes. The app stays installed.

> Why Downloader? File managers such as X-plore often fail on Google TV with Google sign-in errors. Downloader needs no sign-in.

---

## Part 2: Share movies from the PC

### 4. Set up the host
1. Download **MovieShelf-win64.zip** from the same release, right-click it, and choose **Extract All**.
2. Open **MovieShelfHost.exe**.
3. Select **Choose folder** and pick your movies folder.
4. Under **This PC's address**, pick the one that starts with `192.168.` or `10.`, **not** `127.0.0.1`.
5. Type a password with at least 12 characters.
6. Select **Start sharing**. If Windows Firewall asks, allow it on **Private** networks.
7. Leave the window open. Note the **Address** and **Pairing code** it shows.

Windows must treat your Wi-Fi as **Private**: Settings > Network & internet > Wi-Fi > (your network) > **Network profile type** > **Private**.

### 5. Add the PC on the TV
1. Open **Movie Shelf** on the TV. If it's not on the home screen, look in **Apps > See all apps**.
2. Go to **Sources** > **Add server**.
3. Fill in, using the remote:
   - **Host address**: the PC's address, only the numbers, for example `192.168.1.20`
   - **Pairing code**: the code from the host window
   - **Host password**: the password you chose
   - **Name** is optional
4. Select **Add server**. Your movies appear.

The app always uses port 8443, so you never type a port.

To add more PCs, run the host on each one and repeat step 5. Their movies merge into one library. If two PCs have the same movie, its page has a **Play from** button to choose which PC to stream from.

---

## Updating
Repeat step 3 with the newer link. Your servers and settings are kept.

## If something goes wrong

| What you see | What to do |
|---|---|
| Downloader says the app can't be installed | Redo step 2 and make sure **Downloader** is the app allowed. |
| "App not installed" when updating | Uninstall Movie Shelf from the TV and install it again. You'll need to add your servers again. |
| The TV can't connect to the PC | Check that the host window is open and sharing. Make sure the TV and PC are on the same Wi-Fi, not a guest network, and not split into separate 2.4 GHz and 5 GHz networks. Make sure the Windows network profile is **Private**. |
| Still can't connect | Some routers stop devices from talking to each other ("AP isolation" or "client isolation"). Turn that off in the router settings. |
| Wrong address | The address must start with `192.168.` or `10.`. `127.0.0.1` only works on the PC itself. |
| A movie has no poster | Put a `cover.jpg` in the movie's folder, then stop and start sharing on the host. |
| New movies don't show up | Stop and start sharing on the host, then reopen the app. |

Keep your password and pairing code private. Movie Shelf only works on your home network. It does not need router port forwarding.
