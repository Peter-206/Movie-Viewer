# Movie Shelf

Movie Shelf is a Windows movie viewer with a separate host app for sharing a movie folder from another PC, plus an Android TV app that streams from those hosts. The viewer combines the servers and local folders you add. Local folders are read directly from disk.

## Get started

Download `MovieShelf-win64.zip` from [Releases](https://github.com/Peter-206/Movie-Viewer/releases), extract it, and open `MovieShelfViewer.exe`. If no release has been published yet, build the ZIP using the instructions below. To share a folder from another PC, run `MovieShelfHost.exe` on that PC. The host window shows the address and pairing code needed by the viewer.

For simple step by step setup, including passwords, local folders, and multiple PCs, read the [setup guide](.playback/README.md).

## Installing on Android TV / Google TV

Install **Downloader by AFTVnews** from the TV's Play Store, allow it to install apps, and type the APK link from the latest release. Then run `MovieShelfHost.exe` on a PC on the same Wi-Fi and add it on the TV under **Sources > Add server**.

Read the full step by step guide in [INSTALL-ON-TV.md](INSTALL-ON-TV.md). Each release also has `MovieShelfTV-<version>.zip` with the APK and the same guide.

## Build from source

The current app uses Rust for the host service and Electron for the desktop apps. Build and package it with `.playback/build-release.ps1`. The ZIP contains both Windows executables and their required helper files. Python is not used by the app or its build.

The Android TV app is Kotlin with Compose for TV and Media3, in `.playback/tv`. Build it with Gradle (`gradlew assembleRelease`) using JDK 17 or later and the Android SDK. Release signing reads `MOVIE_SHELF_TV_KEYSTORE`, `MOVIE_SHELF_TV_STORE_PASSWORD`, `MOVIE_SHELF_TV_KEY_ALIAS` and `MOVIE_SHELF_TV_KEY_PASSWORD`. Without them it uses debug signing.

See [CONTRIBUTING.md](CONTRIBUTING.md) for prerequisites and exact build and test commands. See [RELEASING.md](RELEASING.md) for version tags and draft releases.

## License and data

Original code is licensed under [MIT](LICENSE), copyright Peter-206. Commercial use is allowed with the required copyright and license notices preserved. Bundled dependencies have their own [notices](THIRD-PARTY-NOTICES.md).

Movies, artwork, private settings and databases are excluded from Git and release packages. The app reads local artwork and does not include an online cover downloader. Read [data and rights](DATA-AND-RIGHTS.md) and [security guidance](SECURITY.md) before sharing a library. Use a trusted private network. The current Windows package is unsigned.
