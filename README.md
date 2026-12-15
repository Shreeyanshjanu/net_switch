# net_switch — Quick 4G / 5G switch (Flutter + Kotlin)

Android app with a **Quick Settings tile** that switches the preferred network
between **5G Auto** and **4G / LTE** (preferred or LTE-only). The Flutter UI
shows the live network, current mode, device compatibility, and setup help.
All telephony and privilege logic lives in Kotlin.

> **Important:** A normal Android app **cannot** change the network mode.
> This app uses **Shizuku** (ADB-shell privileges, no root) or **root**.
> It never fakes a toggle. Every change is read back from Telephony before
> the UI or tile shows it.

---

## 1. Architecture

```
Flutter (lib/)                              Kotlin (android/app/src/main/kotlin/...)
┌──────────────────────────┐  MethodChannel  ┌──────────────────────────────────────────┐
│ HomeScreen               │ ──────────────► │ MainActivity (channel handlers)          │
│ NetworkPlatformService   │  EventChannel   │        │                                 │
│ NetworkStatus (model)    │ ◄────────────── │        ▼                                 │
└──────────────────────────┘  live RAT label │ NetworkController (singleton)  ◄── NetworkTileService (QS tile)
                                             │   ├── TelephonyMonitor  (unprivileged reads)
                                             │   │     SubscriptionManager, TelephonyCallback,
                                             │   │     TelephonyDisplayInfo, CarrierConfigManager
                                             │   └── PrivilegeBridge   (Shizuku / root)
                                             │         ├── NetworkSwitchUserService (AIDL, shell UID)
                                             │         ├── ShellRunner (su path)
                                             │         └── NetworkModeLogic (pure Kotlin, unit-tested)
                                             └──────────────────────────────────────────┘
```

| File | Role |
|---|---|
| `priv/NetworkModeLogic.kt` | Bitmask math, parsing `cmd phone` output, mode classification, command building. Pure Kotlin. |
| `priv/PrivilegeBridge.kt` | Picks the backend (Shizuku → root → none), binds the Shizuku UserService, reads/writes the mask, verifies by read-back. |
| `priv/NetworkSwitchUserService.kt` | Runs inside Shizuku as UID 2000 (or 0). Only exposes the get/set commands. |
| `priv/ShellRunner.kt` | Process runner with timeout and separate stdout/stderr capture. |
| `telephony/TelephonyMonitor.kt` | SIM list, live 5G NSA/SA/LTE+ label, best-effort 4G/5G capability detection. |
| `NetworkController.kt` | Shared state for the app and tile: snapshot, switching lock, prefs (SIM slot, tile 4G mode, remembered 2G/3G bits). |
| `qs/NetworkTileService.kt` | The Quick Settings tile. |
| `MainActivity.kt` | MethodChannel `com.example.net_switch/methods` and EventChannel `com.example.net_switch/events`. |

## 2. How switching actually works

Android 12+ stores an **allowed network types bitmask** per reason
(`USER`, `CARRIER`, `POWER`, `ENABLE_2G`). The modem uses the intersection.
AOSP ships a shell command that edits the `USER` reason:

```
cmd phone get-allowed-network-types-for-users -s <slot>        # prints e.g. GPRS|EDGE|UMTS|...|LTE|NR
cmd phone set-allowed-network-types-for-users -s <slot> <bin>  # <bin> = binary bitmask string
```

`TelephonyShellCommand` only accepts these from **shell (2000) or root (0)**
(`checkShellUid()`), see
[TelephonyShellCommand.java](https://android.googlesource.com/platform/packages/services/Telephony/+/refs/heads/main/src/com/android/phone/TelephonyShellCommand.java).
Two details the code handles:

* `set-...` **exits 0 even on failure**. Success is decided from stdout
  (`... completed` vs `... failed`), and the result is then read back.
* CDMA names are printed as `CDMA - EvDo rev. 0`, `CDMA - 1xRTT`, and so on
  (`TelephonyManager.getNetworkTypeName`), not `EVDO_0`.

Bit `n` = `1 << (NETWORK_TYPE_n - 1)`. The key bits are **LTE = 4096** and **NR = 524288**.

| Mode | Mask rule |
|---|---|
| 5G Auto | current mask + NR + LTE (keeps 2G/3G fallback) |
| 4G / LTE preferred | current mask − NR (keeps 2G/3G fallback for calls) |
| 4G / LTE only | LTE (+ LTE_CA). Needs VoLTE for calls. |

When leaving LTE-only, the previously seen 2G/3G bits are restored (saved per SIM).
"5G only" is deliberately not offered. Most networks are 5G NSA and need an LTE anchor.

## 3. Permissions & API requirements

| Permission / API | Level | Granted to this app? | Used for |
|---|---|---|---|
| `READ_PHONE_STATE` | dangerous (runtime) | Yes, user prompt | SIM list, data network type, display info, carrier config |
| `ACCESS_NETWORK_STATE` | normal | Yes | – |
| `MODIFY_PHONE_STATE` | signature\|privileged | **No** (not even via `pm grant`) | `setAllowedNetworkTypesForReason()` |
| `READ_PRIVILEGED_PHONE_STATE` | signature\|privileged | **No** | `getAllowedNetworkTypesForReason()`, `getSupportedRadioAccessFamily()` |
| Carrier privileges | SIM-certificate match | Only carrier-signed apps | Alternative to the above |
| Shizuku (shell UID 2000) | user-started via Wireless debugging | Yes, after authorizing | Runs `cmd phone …` |
| Root (UID 0) | Magisk/KernelSU | Optional | Runs `cmd phone …` via `su -c` |

* `setPreferredNetworkType()` is deprecated and was replaced by `setAllowedNetworkTypesForReason()` in API 31.
* Writing `Settings.Global.preferred_network_mode` (even with `WRITE_SECURE_SETTINGS`) does **not**
  reliably reach the modem on Android 12+, so it is not used.
* **Android < 12:** the `allowed-network-types` shell commands do not exist. The app shows
  "Android 12+ required" and offers a button to open system network settings.
* Shizuku must be restarted after every reboot (Wireless debugging), unless started with root.

## 4. Compatibility

| Platform | Shizuku | Root | Notes |
|---|---|---|---|
| Pixel / stock-like (Android 12–16), incl. **Motorola** (moto g85 5G) | ✅ | ✅ | Stock `cmd phone` behaviour. |
| Samsung One UI | ✅ mostly | ✅ | UserService (not `Shizuku.newProcess`) is used. Some carrier CSCs enforce the `CARRIER` reason. |
| Xiaomi / Redmi / POCO (HyperOS/MIUI) | ✅ with extra toggle | ✅ | Enable *USB debugging (Security settings)*. Some builds reset network type after reboot. |
| OPPO / OnePlus / Realme (ColorOS/OxygenOS) | ✅ with extra toggle | ✅ | Enable *Disable permission monitoring* in Developer options. |
| Carrier-locked (e.g. US carriers) | ⚠️ partial | ⚠️ partial | Carrier mask is intersected. User change can be accepted but have no effect. |
| Android 11 and older | ❌ | ❌ | No allowed-network-types shell command. |
| Wi-Fi-only tablets | ❌ | ❌ | No telephony radio. App shows "No cellular radio". |

5G capability: `getSupportedRadioAccessFamily()` needs a privileged permission. The app
tries it, then falls back to "connected to 5G" (TelephonyDisplayInfo) or carrier config
`KEY_CARRIER_NR_AVAILABILITIES_INT_ARRAY` (NSA/SA). Otherwise it reports *Unknown*.

## 5. Build & test on your PC

Requirements: Flutter (stable), Android SDK, JDK 17, a USB/wireless ADB connection.

```bash
git pull
# The repo only contains the custom files. Generate the standard Flutter Android
# scaffolding (Gradle wrapper, settings.gradle.kts, styles, launcher icons).
# Existing files are NOT overwritten:
flutter create . --project-name net_switch --org com.example --platforms android

flutter pub get
flutter analyze
flutter test                                   # Dart model + widget tests

cd android
./gradlew :app:testDebugUnitTest               # Kotlin unit tests (NetworkModeLogicTest)
#   Windows: gradlew.bat :app:testDebugUnitTest
cd ..

flutter build apk --debug
flutter install                                # or: adb install -r build/app/outputs/flutter-apk/app-debug.apk
```

### On-device test (phone)

1. **Check the ROM command from the PC first:**
   ```bash
   adb shell cmd phone get-allowed-network-types-for-users -s 0
   # e.g. GPRS|EDGE|UMTS|HSDPA|HSUPA|HSPA|LTE|HSPA+|GSM|LTE_CA|NR
   ```
2. Install **Shizuku** from Play Store. Turn on Developer options → **Wireless debugging**.
   Then Shizuku → *Start via Wireless debugging* → pair.
   (Or from the PC: `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh`.)
3. Open the app → **Grant phone permission** → **Authorize Shizuku**.
   The *Privilege backend* row should show `Shizuku (ADB shell)`.
4. Tap **4G / LTE preferred**. The chip changes to *4G / LTE Preferred*, and the status bar
   drops from 5G to 4G within a few seconds. Verify from the PC:
   ```bash
   adb shell cmd phone get-allowed-network-types-for-users -s 0   # NR must be gone
   ```
5. Tap **Add tile to Quick Settings** (Android 13+ prompt), or add the "4G / 5G" tile by editing
   Quick Settings. Pull down the shade and tap the tile. The label changes
   *5G Auto ↔ 4G / LTE* after the read-back.
6. Negative tests: stop Shizuku → the tile says *Tap to set up* and opens the app. The app
   shows the reason and a *system network settings* button.
7. Logs: `adb logcat | grep -i -E "net_switch|Telephony|Shizuku"`

**Restore the default if anything goes wrong:** tap *5G Auto* in the app, or choose 5G in
Settings → Network → *Preferred network type*, or from the PC:
`adb shell cmd phone set-allowed-network-types-for-users -s 0 10001101001110000111`
(GSM/UMTS/HSPA + LTE + NR).

## 6. Risks / undocumented behaviour

* `cmd phone` commands are AOSP **shell test commands**, not a public SDK API. They have been
  stable from Android 12 through current `main`, but an OEM could remove or change them. The app
  detects "Unknown command" and refuses to switch.
* The Shizuku UserService only exposes the two fixed commands, and the bitmask argument is
  validated as binary digits, so no arbitrary shell access is possible.
* Carrier policy (`ALLOWED_NETWORK_TYPES_REASON_CARRIER`) can still block 5G even when the user
  mask allows it.
