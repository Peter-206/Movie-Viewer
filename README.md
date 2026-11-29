# Movie Shelf

Movie Shelf is a Windows movie viewer with a separate host app for sharing a movie folder from another PC, plus an Android TV app that streams from those hosts. The viewer combines the servers and local folders you add. Local folders are read directly from disk.

## Get started

Download `MovieShelf-win64.zip` from [Releases](https://github.com/Peter-206/Movie-Viewer/releases), extract it, and open `MovieShelfViewer.exe`. If no release has been published yet, build the ZIP using the instructions below. To share a folder from another PC, run `MovieShelfHost.exe` on that PC. The host window shows the address and pairing code needed by the viewer.

For simple step by step setup, including passwords, local folders, and multiple PCs, read the [setup guide](.playback/README.md).

## Installing on Android TV / Google TV

You need only the TV remote and a Windows PC with your movies. Each release also has `MovieShelfTV-<version>.zip` with the APK and these steps as a text file.

1. **Same network.** Put the PC and the TV on the same Wi-Fi. Windows must treat that Wi-Fi as Private: **Settings > Network & internet > Wi-Fi > (your network) > Network profile type > Private**.
2. **Get Downloader.** On the TV, open the Play Store and install **Downloader by AFTVnews**.
3. **Let Downloader install apps.** On Google TV, go to **Settings > Apps > Downloader > Privacy** (or **Security**) and turn on installing or modifying apps. On other Android TVs, use **Settings > Apps > Security & restrictions > Unknown sources** and turn on Downloader.
4. **Install Movie Shelf.** Open Downloader, type the direct APK link from the latest release, press **Go**, then **Install**. For 0.5.2 the link is
   `https://github.com/Peter-206/Movie-Viewer/releases/download/v0.5.2-alpha/MovieShelfTV-0.5.2.apk`
   File managers such as X-plore can fail on Google TV with Google sign-in errors, so Downloader is the recommended way.
5. **Share from the PC.** Extract `MovieShelf-win64.zip` and open `MovieShelfHost.exe`. Select **Choose folder**, pick the address that starts with `192.168.` or `10.` (not `127.0.0.1`), set a password of at least 12 characters, and select **Start sharing**. Allow it through Windows Firewall on Private networks. Leave the window open and note the address and pairing code. The app always uses port 8443.
6. **Add the PC on the TV.** Open **Movie Shelf > Sources > Add server** and enter the PC's address, the pairing code and the password. Repeat for more PCs to combine them into one library.

To update, repeat step 4 with the newer link. Your servers and settings are kept.

**Can't connect?** Usually the TV and PC are on different networks (a guest network, or 2.4 GHz and 5 GHz showing up as separate networks), the Windows network profile is Public, or the router blocks devices from talking to each other (AP or client isolation).

## Build from source

The current app uses Rust for the host service and Electron for the desktop apps. Build and package it with `.playback/build-release.ps1`. The ZIP contains both Windows executables and their required helper files. Python is not used by the app or its build.

The Android TV app is Kotlin with Compose for TV and Media3, in `.playback/tv`. Build it with Gradle (`gradlew assembleRelease`) using JDK 17 or later and the Android SDK. Release signing reads `MOVIE_SHELF_TV_KEYSTORE`, `MOVIE_SHELF_TV_STORE_PASSWORD`, `MOVIE_SHELF_TV_KEY_ALIAS` and `MOVIE_SHELF_TV_KEY_PASSWORD`. Without them it uses debug signing.

See [CONTRIBUTING.md](CONTRIBUTING.md) for prerequisites and exact build and test commands. See [RELEASING.md](RELEASING.md) for version tags and draft releases.

## License and data

Original code is licensed under [MIT](LICENSE), copyright Peter-206. Commercial use is allowed with the required copyright and license notices preserved. Bundled dependencies have their own [notices](THIRD-PARTY-NOTICES.md).

Movies, artwork, private settings and databases are excluded from Git and release packages. The app reads local artwork and does not include an online cover downloader. Read [data and rights](DATA-AND-RIGHTS.md) and [security guidance](SECURITY.md) before sharing a library. Use a trusted private network. The current Windows package is unsigned.
