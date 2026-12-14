# Snow Run Mobile — experimental Android prototype

The source files and images are the same as the previously compiled prototype. The workflow now builds directly from the repository instead of extracting a base64 ZIP. Android SDK 35, Java 17, Gradle 8.9, Android Gradle Plugin 8.7.3; minSdk 30, targetSdk 35.

## Build
Commit the files at the repository root, including `.github/workflows/build.yml`. The workflow runs on a push to main or manually from Actions. Download the `SnowRun-Mobile-APK` artifact after a successful run. APK signature and manifest metadata are checked during the build. Debug signing is for development, not distribution.

## Permissions and limits
The current prototype declares an Accessibility Service with window content retrieval, gesture dispatch and screenshot capabilities. These are sensitive permissions. It checks the active root package for `com.roblox.client` before capture and gesture dispatch; the screenshot API currently captures the whole default display, not only the Roblox window. Screenshots are processed in memory and there is no INTERNET permission, storage permission or screenshot upload in the inspected source. This does not constitute a full security audit. The floating overlay is created when the service connects. Gesture and detection behavior has not been validated on a real device. Use only if permitted by the game.

The original APK was blocked by Google Play Protect. Restructuring does not remove that warning or establish that the app is safe. Keep Play Protect enabled; review permissions and app behavior before pursuing Google's developer appeal process if needed.
