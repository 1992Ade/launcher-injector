# Launcher Injector

> An Xposed module (LSPosed / Vector) that makes any Android activity, including activities of system apps, show up in the launcher's app drawer. **No APK patching, no broken signatures.**

[![Build APK](../../actions/workflows/build.yml/badge.svg)](../../actions/workflows/build.yml)
[![Release APK](../../actions/workflows/release.yml/badge.svg)](../../actions/workflows/release.yml)

## Why

On Android, an app only appears in the app drawer if at least one of its activities declares this in its `AndroidManifest.xml`:

```xml
<intent-filter>
    <action android:name="android.intent.action.MAIN"/>
    <category android:name="android.intent.category.LAUNCHER"/>
</intent-filter>
```

Many system apps don't. They can only be reached from Settings or through a deep link. A typical case is **Advanced Privacy** on **/e/OS**: it lives in Settings but is nowhere to be found in the drawer.

The usual workarounds all have drawbacks:

- **Patching the APK** (apktool, MT Manager, NP Manager) breaks the signature. The app loses its privileged system permissions, and you have to redo it after every OTA update.
- **A systemless Magisk replacement** has the same signature problem and the same maintenance burden.
- **A home screen shortcut** (Activity Launcher, App Manager) works, but it is not a real entry in the app drawer.

This module takes the clean route. Inside `system_server`, it adds the selected activities to the package manager's answer on the fly. To the launcher, they look as if they had declared `LAUNCHER` all along. Nothing is written to the system and no file is modified, so it is fully reversible.

## How it works

```
┌─────────────┐   "which activities are MAIN + LAUNCHER?"   ┌───────────────────────┐
│  Launcher   │ ──────────────────────────────────────────▶ │     system_server     │
└─────────────┘                                             │                       │
       ▲                                                    │ queryIntentActivities │
       │            List<ResolveInfo>                       │   Internal  ◀── hook  │
       │       (+ the injected activities)                  │                       │
       └─────────────────────────────────────────────────── └───────────┬───────────┘
                                                                        │ reads the targets
                                                            ┌───────────┴───────────┐
                                                            │  XSharedPreferences   │
                                                            │   (module settings)   │
                                                            └───────────────────────┘
```

- **Xposed scope**: `android` (System Framework), where the hook runs, plus the module's own app (`fr.trollbox.injector`), which lets the framework share the settings with `system_server` and powers the self-check in the UI.
- **Hook**: `queryIntentActivitiesInternal`, the internal resolver behind both `PackageManager.queryIntentActivities` and `LauncherApps.getActivityList`. The second one is what Launcher3 and most modern launchers use. The class is `ComputerEngine` on Android 13+, `PackageManagerService$ComputerEngine` on Android 12, and `PackageManagerService` on Android 9 to 11.
- **Trigger**: only queries for `action=MAIN` + `category=LAUNCHER`, and never explicit queries that name a component.
- **Per-package queries**: when the launcher queries a single package, only the targets of that package are injected, so no duplicates show up under other apps.
- **Injection**: for each selected `(package, activity)` pair, a `ResolveInfo` is built from `AppGlobals.getPackageManager().getActivityInfo(...)` and appended to the result. Disabled activities are skipped.
- **Icon and label** shown in the drawer are the target activity's own, not the module's.

## Requirements

- Android **9+** for the hook (the app itself installs on Android 8.0+, minSdk 26).
- A rooted device with an active Xposed framework:
  - **Vector** (JingMatrix): all versions.
  - **LSPosed**: all versions, including 2.x.
- A launcher that uses the system package manager. All mainstream launchers do: Bliss, Lawnchair, Nova, Pixel Launcher, and others.

### Xposed API

The module uses the **legacy Xposed API 82** (`de.robv.android.xposed:api:82`) and declares `xposedminversion=93`, which turns on the *new XSharedPreferences* so `system_server` can read the module's settings.

Current frameworks support API 82 and the modern libxposed API 101+. The modern API 100 has been dropped by LSPosed 2.0.1+ and Vector 2.1+. API 82 is therefore the only one that works on every framework version, old and new.

## Installation

### Option 1: download a prebuilt APK (recommended)

1. Open the **Releases** page of this repository.
2. Download `launcher-injector-vX.Y.apk`.
3. Install it on your device.

### Option 2: build with GitHub Actions

1. Fork this repository.
2. **Actions** tab → **Build APK** workflow → **Run workflow**.
3. When the run is green, download the `launcher-injector-debug` artifact.

### Option 3: build locally

```bash
git clone https://github.com/<user>/launcher-injector.git
cd launcher-injector
./gradlew assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk
```

Or open the folder in **Android Studio** and use Build → Build APK.

## Usage

1. Install the APK.
2. Open **LSPosed** or **Vector** → **Modules** → enable **Launcher Injector**.
3. In its scope, check **both** **System Framework** (`android`) and **Launcher Injector** itself. Both are preselected on a fresh install. Some frameworks only apply the scope once at least one entry other than the module itself is checked.
4. **Reboot.**
5. Open Launcher Injector:
   - Tap **Add an activity**.
   - Pick the target app. System apps are listed first, marked with ⚙.
   - Pick the activity to inject. Each activity shows whether it is `exported`: only exported activities can be started by a launcher.
6. Each entry shows a live self-check: **✓ visible to launchers** means the hook answers launcher queries with this activity. **✗ not injected** means it does not (see Debugging).
7. **Reboot**, or restart your launcher, so it rebuilds its drawer.
8. The activity now shows up in the app drawer with its own icon and label.

To remove an entry, long-press it in the list, tap **Remove**, then reboot.

The status line at the top tells you whether the framework loaded the module. If it shows **"Module not active"**, your choices are saved but the system cannot read them: enable the module with both scopes, reboot, and reopen the app.

## Example: Advanced Privacy on /e/OS

| Field             | Value                                                                  |
|-------------------|------------------------------------------------------------------------|
| Package           | `foundation.e.advancedprivacy`                                         |
| Activity          | `foundation.e.advancedprivacy.main.MainActivity`                       |
| Exported          | ✓                                                                      |
| Original category | `android.intent.category.INFO` on /e/OS release builds, which is why it is missing from the drawer |

## Languages

The app is available in English (default), French, German, Spanish, Italian, Portuguese, Dutch, Polish, Russian, Turkish, Simplified Chinese and Japanese. It follows the system language. On Android 13+, you can also pick its language under Settings → Apps → Launcher Injector → Language.

Translations live in `app/src/main/res/values-<lang>/strings.xml`. To add a language, copy `values/strings.xml` into a new `values-<lang>` folder, translate it, and add the locale to `app/src/main/res/xml/locales_config.xml`.

## Module icon

The icon comes from [TrollBox](https://github.com/1992Ade/TrollBox) (a white cube on an orange-to-purple gradient), generated from its `Resources/icon-1024.png`:

- `mipmap-*dpi/ic_launcher.png` and `ic_launcher_round.png`: rounded-square and round versions for Android 7 and below.
- `drawable-nodpi/ic_launcher_art.png`: background layer of the adaptive icon on Android 8+ (432×432, i.e. 108 dp). The whole original icon fits the 72 dp area launchers display, and the hidden 18 dp margins continue its diagonal gradient. The cube keeps its original proportions instead of being zoomed in.

To change the icon, replace these files, keeping the same names and sizes.

## Limitations

| Limitation | Details |
|------------|---------|
| Non-exported activity | The launcher cannot start an activity marked `exported="false"` (SecurityException). The picker warns about it. Working around it would also require hooking `ActivityTaskManagerService`, which this version does not do. |
| Reboot required | After enabling the module and after every change. Launchers cache their drawer, and a reboot guarantees a fresh read. |
| Framework must be active | The settings are only readable by `system_server` when the module is enabled in LSPosed or Vector. The app shows a warning otherwise. |
| ROM changes | The hook targets AOSP internals. A heavily modified ROM could rename them. The module then does nothing and logs it. |

## Debugging

The hook logs to logcat with the `LauncherInjector` tag:

```bash
adb logcat | grep LauncherInjector
```

At boot, it reports whether the settings file is readable and which `queryIntentActivitiesInternal` methods were hooked. If it says nothing was found, your ROM uses different internals: open an issue with the log and your Android version.

How to read the app's indicators:

| Status line | Entry | Meaning |
|-------------|-------|---------|
| Module not active | any | The framework did not load the module into its own app: check that it is enabled with both scopes, then reboot. |
| Module active | ✗ not injected | The module is loaded, but the `system_server` hook does not answer. Check the logcat lines above (settings file readable? methods hooked?). |
| Module active | ✓ visible to launchers | The injection works. If the drawer still lacks the activity, reboot or restart the launcher. |

## Project layout

```
launcher-injector/
├── .github/workflows/
│   ├── build.yml          ← builds a debug APK on every push, or manually
│   └── release.yml        ← creates a GitHub Release with the APK on every vX.Y tag
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/xposed_init           ← points to XposedHook
│       ├── java/fr/trollbox/injector/
│       │   ├── MainActivity.kt          ← picker UI
│       │   └── XposedHook.kt            ← the system_server hook
│       └── res/
│           ├── values*/strings.xml      ← English + 11 translations
│           ├── xml/locales_config.xml   ← per-app language list (Android 13+)
│           └── mipmap-*/, drawable*/    ← icons
├── gradle/wrapper/
├── gradlew
├── build.gradle.kts
├── settings.gradle.kts
└── README.md
```

## Signing

By default, each release APK is signed with a **throwaway key generated for that build**, the same way debug builds are signed. Nothing to configure: the APK installs right away.

The catch: two versions never share the same key, so Android refuses to install a new version over the previous one. **Uninstall the old version first.** Your list of injected activities is lost with it, so add them again after installing.

### Optional: persistent key

To get updates that install over the previous version, sign with your own key, stored in the repository secrets:

1. Create the keystore once (needs a JDK, for instance `brew install openjdk` on macOS):

   ```bash
   keytool -genkeypair -v -storetype PKCS12 -keystore launcher-injector.jks \
     -alias launcherinjector -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Add four secrets under **Settings → Secrets and variables → Actions → New repository secret**:

   | Secret | Value |
   |--------|-------|
   | `KEYSTORE_BASE64` | output of `base64 -i launcher-injector.jks` (macOS) or `base64 -w0 launcher-injector.jks` (Linux) |
   | `KEYSTORE_PASSWORD` | the password you picked |
   | `KEY_ALIAS` | `launcherinjector` |
   | `KEY_PASSWORD` | the same password (PKCS12 uses one password) |

3. Back up the keystore and its password outside the repository.

The **Release APK** workflow picks the key up automatically when `KEYSTORE_BASE64` is set. Keep that key forever from then on.

## Publishing a release

Every pushed tag creates a GitHub Release with the APK attached:

```bash
git tag v1.0
git push origin v1.0
```

Or manually: **Actions** → **Release APK** → **Run workflow**, then enter the tag.

## License

MIT. Provided as is, with no warranty. Changing the behavior of `system_server` is your own responsibility.
