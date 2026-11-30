# Launcher Injector

> Module LSPosed qui rend n'importe quelle activité Android (y compris une activité d'app système) visible dans le tiroir du launcher, **sans patcher d'APK** et **sans casser aucune signature**.

[![Build APK](../../actions/workflows/build.yml/badge.svg)](../../actions/workflows/build.yml)
[![Release](../../actions/workflows/release.yml/badge.svg)](../../actions/workflows/release.yml)

## Pourquoi

Sur Android, une app n'apparaît dans le tiroir du launcher que si au moins une de ses activités déclare dans son `AndroidManifest.xml` :

```xml
<intent-filter>
    <action android:name="android.intent.action.MAIN"/>
    <category android:name="android.intent.category.LAUNCHER"/>
</intent-filter>
```

Beaucoup d'apps système ne le font pas : elles sont accessibles seulement via les Paramètres ou un deep-link. Cas typique sur **/e/OS** : `Advanced Privacy` est dans les paramètres mais introuvable dans le drawer.

Les solutions classiques sont lourdes :

- **Patcher l'APK** (apktool, MT Manager, NP Manager) → casse la signature, l'app perd ses permissions système privilégiées, à refaire à chaque OTA.
- **Module Magisk systemless replace** → même problème de signature, maintenance à chaque mise à jour.
- **Raccourci sur l'écran d'accueil via Activity Launcher** → fonctionne mais pas de vraie entrée dans le drawer.

Ce module fait la chose propre : il injecte le résultat à la volée dans la réponse du résolveur interne du gestionnaire de paquets, directement dans `system_server`. Côté launcher, l'activité semble déclarer LAUNCHER d'origine. Aucune donnée persistée côté système, aucun fichier modifié, totalement réversible.

## Comment ça marche

```
┌─────────────┐    queryIntentActivities(MAIN+LAUNCHER)    ┌──────────────────┐
│   Launcher  │ ─────────────────────────────────────────▶ │   system_server  │
└─────────────┘                                            │                  │
       ▲                                                   │ queryIntent-     │
       │           List<ResolveInfo>                       │ ActivitiesInternal│
       │     (+ nos activités injectées)                   │                  │
       └──────────────────────────────────────────────── ◀─│  ← hook LSPosed  │
                                                           └──────────────────┘
                                                                    ▲
                                                                    │ lit la liste
                                                                    │ des cibles
                                                           ┌────────┴──────────┐
                                                           │ XSharedPreferences │
                                                           │ (UI du module)     │
                                                           └────────────────────┘
```

- **Scope LSPosed** : `android` uniquement.
- **Hook** : `queryIntentActivitiesInternal`, le résolveur interne par lequel passent à la fois `PackageManager.queryIntentActivities` et `LauncherApps.getActivityList` (utilisé par Launcher3 et la plupart des launchers récents). Classe `ComputerEngine` sur Android 13+, `PackageManagerService` sur Android 9 à 12.
- **Requêtes par package** : si le launcher interroge un seul package, seules les cibles de ce package sont injectées (pas de doublons sous d'autres apps).
- **Déclenchement** : seulement quand l'Intent demandé est `action=MAIN` + `category=LAUNCHER`.
- **Injection** : pour chaque paire `(package, activité)` sélectionnée dans l'UI, un `ResolveInfo` est construit via `AppGlobals.getPackageManager().getActivityInfo(...)` et ajouté au résultat renvoyé au launcher.
- **Icône & nom** affichés dans le drawer = ceux déclarés dans le manifest de l'activité cible (donc l'icône originelle de l'app, pas celle du module).

## Prérequis

- Android **9+** pour le hook (l'app s'installe dès Android 8.0, minSdk 26).
- Téléphone rooté avec un framework Xposed actif :
  - **Vector** (JingMatrix, successeur recommandé) : toutes versions.
  - **LSPosed** : toutes versions, y compris 2.x.
- Le module utilise l'**API Xposed legacy 82** (`de.robv.android.xposed:api:82`), avec `xposedminversion=93` pour activer le nouveau `XSharedPreferences`. Les frameworks actuels supportent l'API 82 et l'API moderne 101+. L'API moderne 100 n'est plus supportée par LSPosed 2.0.1+ ni par Vector 2.1+ : c'est pour ça que le module reste en legacy, la seule API qui marche partout.
- Un launcher qui respecte `queryIntentActivities` (c'est le cas de tous les launchers mainstream : Bliss, Lawnchair, Nova, Pixel Launcher, etc.).

## Installation

### Option 1 — Télécharger un APK compilé (recommandé)

1. Aller dans l'onglet **Releases** du repo.
2. Télécharger `launcher-injector-vX.Y-debug.apk`.
3. L'installer sur le téléphone.

### Option 2 — Compiler via GitHub Actions

1. Fork ce repo.
2. Onglet **Actions** → workflow **Build APK** → **Run workflow**.
3. Quand le run est vert, télécharger l'artifact `launcher-injector-debug`.

### Option 3 — Compiler localement

```bash
git clone https://github.com/<user>/launcher-injector.git
cd launcher-injector
./gradlew assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk
```

Ou ouvrir le dossier dans **Android Studio** et Build → Build APK.

## Utilisation

1. Installer l'APK.
2. Ouvrir **LSPosed Manager** → onglet **Modules** → activer **Launcher Injector**.
3. Cocher la scope **Android System** (normalement déjà pré-cochée).
4. **Reboot**.
5. Ouvrir l'app Launcher Injector :
   - Appuyer sur **Ajouter une activité**.
   - Choisir l'app cible (les apps système sont triées en tête avec un préfixe ⚙).
   - Choisir l'activité à injecter. Chaque activité indique si elle est `exported` : seules les exportées pourront être démarrées par le launcher.
6. **Reboot**.
7. L'activité apparaît dans le tiroir du launcher avec son icône et son nom d'origine.

Pour retirer une entrée : long-press dessus dans la liste, puis **Retirer**, puis reboot.

## Exemple : Advanced Privacy sur /e/OS

| Paramètre          | Valeur                                                         |
|--------------------|----------------------------------------------------------------|
| Package            | `foundation.e.advancedprivacy`                                 |
| Activité           | `foundation.e.advancedprivacy.main.MainActivity`               |
| Exported           | ✓                                                              |
| Catégorie d'origine | `android.intent.category.INFO` (builds release /e/OS), d'où son absence du drawer |

## Icône du module

L'icône est celle de [TrollBox](https://github.com/1992Ade/TrollBox) (cube blanc sur dégradé orange→violet), générée depuis `Resources/icon-1024.png` :

- `mipmap-*dpi/ic_launcher.png` et `ic_launcher_round.png` : versions carrée arrondie et ronde, pour Android 7 et antérieur.
- `drawable-nodpi/ic_launcher_art.png` : version pleine page (432×432) utilisée comme calque de fond de l'adaptive icon (Android 8+). Le cube reste dans la zone sûre, il n'est pas rogné par les masques du launcher.

Pour changer d'icône, remplacer ces fichiers (même noms, mêmes tailles).

## Limites

| Limite | Détail |
|--------|--------|
| Activité `exported="false"` | Le launcher ne pourra pas la démarrer (SecurityException). Le picker affiche un warning. Pour contourner, il faudrait aussi hooker `ActivityTaskManagerService` — pas inclus dans cette version. |
| Reboot requis | Après chaque ajout/retrait et après activation du module. Les launchers cachent leur drawer, un reboot garantit la relecture. |
| `XSharedPreferences` sur Android récent | Le fichier de prefs doit être lisible depuis `system_server`. Le code tente `MODE_WORLD_READABLE` puis chmod. Si les injections ne s'appliquent pas, ouvrir l'UI une fois (ce qui ré-écrit et chmod le fichier). |
| Pas compatible iOS | Oui, c'est marqué. |

## Debug

Les logs du hook sont taggés `LauncherInjector` et visibles dans logcat :

```bash
adb logcat | grep LauncherInjector
```

Vérifier également :

```bash
# Le fichier de prefs doit être en -rw-r--r--
adb shell ls -l /data/data/fr.trollbox.injector/shared_prefs/injector_prefs.xml

# Le module est bien listé par LSPosed
adb shell dumpsys package fr.trollbox.injector | head -20
```

## Structure du projet

```
launcher-injector/
├── .github/workflows/
│   ├── build.yml         ← compile un APK debug à chaque push + manuel
│   └── release.yml       ← crée une Release GitHub avec APK à chaque tag vX.Y
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/xposed_init          ← pointe vers XposedHook
│       ├── java/fr/trollbox/injector/
│       │   ├── MainActivity.kt         ← UI de sélection
│       │   └── XposedHook.kt           ← le hook system_server
│       └── res/                        ← layout, strings, icônes
├── gradle/wrapper/
├── gradlew
├── build.gradle.kts
├── settings.gradle.kts
└── README.md
```

## Publier une version

Une Release GitHub (avec APK attaché) est générée automatiquement à chaque push de tag :

```bash
git tag v1.0
git push origin v1.0
```

Ou manuellement : Actions → **Release APK** → Run workflow → entrer le tag.

## Licence

MIT. Fait maison, aucune garantie, à toi de savoir ce que tu fais quand tu modifies le comportement de `system_server`.
