# DriveReels (Android starter project)

A private, vertical video feed for a folder selected from the Android document picker. On Android devices with Google Drive installed and signed in, choose **Google Drive** in the picker, then select the folder. Android's Storage Access Framework grants this app a persistent read-only URI permission for that folder; the app does not receive unrestricted access to the user's Drive.

## Important scope note
This starter uses Android's system folder picker (Storage Access Framework), not a custom in-app Gmail OAuth screen or the Google Drive REST API. The Google Drive provider handles account selection/sign-in. This is intentionally the simplest narrow-access implementation. If you require a branded Google sign-in screen and Drive API folder picker, that is a separate OAuth + Google Picker integration and requires a Google Cloud project, OAuth client configuration, and testing.

## Build
1. Install Android Studio (current stable) and Android SDK Platform 35.
2. Open this folder (`DriveReels`) in Android Studio.
3. Let Gradle sync. Use JDK 17.
4. Connect an Android phone with USB debugging enabled, or create an emulator.
5. Press **Run**. To create an APK: **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
6. Android Studio writes the debug APK to `app/build/outputs/apk/debug/app-debug.apk`.

## First launch
1. Tap **Connect Google Drive folder**.
2. In the Android picker, open the side navigation menu and select **Google Drive**.
3. Sign in if prompted, navigate to the folder, and tap **Use this folder** / **Allow**.
4. The app lists video files and plays them vertically. Swipe up/down to move between videos.

## Included in this starter
- Selected-folder access via persisted read-only URI permission
- Vertical swipe feed, autoplay, tap to pause/resume
- Loop and mute settings
- Shuffle feed
- Favourites/bookmarks stored locally
- Watched-history tracking
- Library listing and folder switching
- Up to 500 MB rolling Media3 playback cache

## Known limitations / next development steps
- The Android Drive document provider's behavior can vary by Drive app/version. Test streaming with your actual account and network.
- Folder listing is non-recursive in this starter; videos in subfolders are not included.
- The Library screen is a basic index; a dedicated favourites/history playlist screen and direct jump-to-video interaction should be added next.
- The cache is a rolling playback cache, not a guaranteed offline-download manager. Drive may require network access and cached items can be evicted.
- Google Drive video streaming depends on the provider supporting seek/range requests for the selected file. Some formats/codecs may not play on the device.
- This source package has not been compiled or tested on a physical device in this environment. Build and test it in Android Studio before installing it.
