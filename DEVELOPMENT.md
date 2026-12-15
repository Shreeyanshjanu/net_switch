# Developer guide

## Google Play version

The Android release and profile builds use lib/src/store_screen.dart and android/app/src/store. The tile opens Android mobile network settings. Users pick a mode themselves. Optional Phone access displays current service on the data SIM. Network availability and settings menus vary by carrier and OEM. The minimum API is 24 and the target is 36.

The debug build has its own app ID and includes the developer USB helper. Keep it off Google Play. Use a profile build to exercise the store UI without an upload key.

## Build

Use Flutter with Android SDK 36, Build Tools 36.0.0 and JDK 17 or 21. Run from the project root.

    flutter pub get
    flutter analyze
    flutter test
    flutter build appbundle --release

Without signing properties the output is unsigned. Never upload an unsigned bundle. To sign with your existing upload key, create the ignored android/key.properties or set NETWORK_TILE_SIGNING to an external properties file. Use forward slashes for Windows paths. Relative keystore paths resolve against that file.

    storeFile=C:/private/upload.jks
    storePassword=YOUR_STORE_PASSWORD
    keyAlias=YOUR_ALIAS
    keyPassword=YOUR_KEY_PASSWORD

Rebuild and check the upload certificate before submission. Increment the build number in pubspec.yaml before each subsequent upload. Keep the R8 mapping from build/app/outputs/mapping/release with the corresponding bundle.

## Release checks

- Verify actual network settings and tile placement on at least one older Android version and an Android 14+ phone. Test permission denial, dual SIM and no SIM. Confirm no USB helper is required.
- Review [the privacy policy](play/PRIVACY.md) and publish it at a public URL. Enter the URL in Play Console and provide an active support email. Review [the listing](play/LISTING.md), screenshots and store graphics.
- Complete Data safety, content rating and testing requirements in Play Console. This release has no server or analytics. Recheck disclosures whenever dependencies or data use change.
- Use the Play pre-launch report and internal testing before rollout.

## Move an existing tile to the front over USB

Add the tile first. Connect one authorized phone to a trusted Windows PC with Android platform-tools and USB debugging enabled. From this folder run one command in PowerShell.

- Developer app: `.\move-tile-first.ps1`
- GitHub preview: `.\move-tile-first.ps1 -Preview`

This optional script edits the current Android user's saved Quick Settings order once. It uses the undocumented sysui_qs_tiles setting. If Android restores the old order, the script tries the English Motorola Quick Settings editor. Keep the phone unlocked and avoid touching it during setup. The editor fallback requires the tile to be visible without scrolling. Some devices keep fixed controls ahead of custom tiles. Use the Quick Settings editor to change the order again. Neither APK changes tile order on its own.

## Developer USB build only

One Flutter Android app, one Quick Settings tile. No other phone app is required.

## Use it

1. Install the APK and tap **Add tile to Quick Settings**. On older Android versions, edit the shade and drag **4G / 5G** into the active tiles.
2. Without setup, the tile opens mobile network settings. Choose **Preferred network type** if your carrier exposes it.
3. For direct switching on compatible Android 12+ phones, enable USB debugging, connect to a trusted Windows PC with Android platform-tools and accept its debugging prompt. From this folder run the command below in PowerShell.

    .\start-helper.ps1

4. Refresh the app. Look for **One-tap switching enabled** and a readable preference. You can disconnect USB. Repeat setup after a reboot, app update or if Android stops the helper. A reboot stops it without resetting your chosen network mode.
5. Tap the tile to alternate between 5G Auto and 4G preferred. Long press to open the app. The optional Phone permission enables live radio information and SIM selection. Without it, check the selected slot before switching. Use Advanced options only if you need LTE only, which can interrupt calls on networks without VoLTE.

## How it works

Flutter uses MethodChannel for settings and EventChannel for live radio updates. MainActivity and NetworkTileService share NetworkController. TelephonyMonitor uses SubscriptionManager and telephony callbacks. The live connection can remain LTE with 5G Auto selected.

Android restricts [setAllowedNetworkTypesForReason](https://developer.android.com/reference/android/telephony/TelephonyManager#setAllowedNetworkTypesForReason(int,long)) to callers with system or carrier privileges. READ_PHONE_STATE does not grant write access.

The PC starts NetworkHelper from the installed APK as Android shell (owner profile only). It accepts only a readiness check, network reads and bounded numeric network mask writes. The INTERNET permission enables the loopback socket on 127.0.0.1 only. A shell-only content provider supplies a fresh key for each session. Both sides authenticate messages with HMAC-SHA256 and random challenges. No external server or third-party service is involved. Only run this with an APK and PC you trust. USB debugging gives the authorized PC broad access.

The helper uses undocumented app_process and cmd phone interfaces. Android updates, SELinux, OEM firmware or carrier policies can block them. Compatibility depends on the specific build and SIM, including Motorola, Pixel, Samsung and Xiaomi phones. A successful read-back verifies the user preference, not coverage or carrier availability.

## Debug build and test

Use Flutter with the Android SDK and JDK 17 or newer. From the project folder run

    flutter pub get
    flutter analyze
    flutter test
    flutter build apk --debug
    android\gradlew.bat -p android :app:testDebugUnitTest
    adb install -r build\app\outputs\flutter-apk\app-debug.apk
    .\start-helper.ps1

For a device check, read the original mode with the command below (replace 0 with the selected SIM slot). Switch to 4G preferred and verify NR disappears. Switch back to 5G Auto and verify NR returns. Restore the original preference when done. Test away from calls and data transfers.

    adb shell cmd phone get-allowed-network-types-for-users -s 0

The debug APK is for development. Configure a private signing key before distributing a release.
