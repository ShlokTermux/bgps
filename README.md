# BGPS Player (Android 14 SAF Edition)

A complete native Android project (Kotlin + WebView UI + Foreground Service) built specifically for **Android 14 (including Moto G04s)**.

## Why SAF Works Here
On Android 14, `ACTION_OPEN_DOCUMENT_TREE` blocks the storage root (`/storage/emulated/0`), `Download/`, `Android/data/`, and `Android/obb/` — **but it allows a custom top-level folder like `/storage/emulated/0/BGPS`**.

Once you tap **Grant BGPS Folder Access** and choose `BGPS` -> **Use this folder**, the app calls `takePersistableUriPermission()` so access stays saved across app restarts and phone reboots.

## Features
- **True SAF recursive scan**: Finds every `.mp3` inside `BGPS` (including subfolders).
- **Random on every launch**: Picks and auto-plays a random MP3 whenever the app opens.
- **Simple, clear UI**: Full filenames listed cleanly — tap any file to play it immediately.
- **Auto-random after selection**: As soon as a user-selected file ends, the app automatically switches back to random playback.
- **Play / Pause, Restart, Random Next & Seekbar**.
- **True background playback**: Runs in an Android `mediaPlayback` Foreground Service with lock-screen Play/Pause and Random Next notification buttons.

## How to Build the APK
1. Unzip `bgps-player-android-saf.zip`.
2. Open the `bgps-player-android-saf` folder in **Android Studio** (JDK 17, Android SDK 34).
3. Wait for Gradle Sync to finish.
4. Click **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**.
5. Copy the generated `app-debug.apk` to your **Moto G04s** and install it.

## First-Time Setup on Moto G04s (Android 14)
1. Open **BGPS Player** and allow **Notifications** (so background controls appear).
2. Tap **Grant BGPS Folder Access**.
3. Select your **BGPS** folder -> tap **Use this folder** -> **Allow**.
4. Recommended for uninterrupted background audio: **Settings -> Apps -> BGPS Player -> App battery usage -> Unrestricted**.
