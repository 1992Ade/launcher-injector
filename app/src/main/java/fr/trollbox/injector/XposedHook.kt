package fr.trollbox.injector

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Hook loaded into system_server (scope = "android").
 *
 * Launchers get their app list in two ways:
 *  - PackageManager.queryIntentActivities(MAIN + LAUNCHER)  (older launchers)
 *  - LauncherApps.getActivityList()                          (Launcher3 and most modern ones)
 *
 * The second path never goes through the public PackageManagerService binder method:
 * LauncherAppsService calls PackageManagerInternal.queryIntentActivities directly.
 * Both paths end up in the same internal resolver, queryIntentActivitiesInternal:
 *  - Android 13+ : com.android.server.pm.ComputerEngine
 *  - Android 9-12: com.android.server.pm.PackageManagerService
 * We hook that resolver, so every caller sees the injected entries.
 *
 * No APK is modified, no signature broken: the injection happens live in the reply.
 */
class XposedHook : IXposedHookLoadPackage {

    companion object {
        const val TAG = "LauncherInjector"
        const val PREFS_NAME = "injector_prefs"
        const val KEY_TARGETS = "targets" // Set<String> of "pkg/activity"
        // Kept in sync with applicationId in app/build.gradle.kts.
        const val APPLICATION_ID = "fr.trollbox.injector"
    }

    // New XSharedPreferences (LSPosed API 93+, enabled by xposedminversion=93 in the manifest).
    private lateinit var prefs: XSharedPreferences

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == APPLICATION_ID) {
            hookSelf(lpparam)
            return
        }
        if (lpparam.packageName != "android") return

        prefs = XSharedPreferences(APPLICATION_ID, PREFS_NAME)
        XposedBridge.log("$TAG: loaded in system_server, prefs readable=${prefs.file.canRead()}")

        var hooked = 0
        for (className in listOf(
            "com.android.server.pm.ComputerEngine",                       // Android 13+
            "com.android.server.pm.PackageManagerService\$ComputerEngine", // Android 12 / 12L
            "com.android.server.pm.PackageManagerService"                 // Android 9-12
        )) {
            val cls = XposedHelpers.findClassIfExists(className, lpparam.classLoader) ?: continue
            val n = XposedBridge.hookAllMethods(cls, "queryIntentActivitiesInternal", injectHook).size
            if (n > 0) XposedBridge.log("$TAG: hooked $n x $className.queryIntentActivitiesInternal")
            hooked += n
        }
        if (hooked == 0) {
            XposedBridge.log("$TAG: no queryIntentActivitiesInternal found, module inactive on this ROM")
        }
    }

    /**
     * Runs inside the module's own app (it is part of the scope). Lets the UI know the
     * framework loaded the module, so it can tell "not enabled" apart from "enabled but
     * the injection does not work on this ROM".
     */
    private fun hookSelf(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            XposedHelpers.findAndHookMethod(
                "fr.trollbox.injector.ModuleStatus", lpparam.classLoader,
                "isActive", XC_MethodReplacement.returnConstant(true)
            )
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: self hook failed: $t")
        }
    }

    private val injectHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            try {
                // This resolver runs very often: bail out as early and cheaply as possible.
                val intent = param.args.firstOrNull { it is Intent } as? Intent ?: return
                if (intent.action != Intent.ACTION_MAIN) return
                if (intent.categories?.contains(Intent.CATEGORY_LAUNCHER) != true) return
                if (intent.component != null) return // explicit query, never inject

                @Suppress("UNCHECKED_CAST")
                val current = param.result as? List<ResolveInfo> ?: return

                if (prefs.hasFileChanged()) prefs.reload()
                val targets = prefs.getStringSet(KEY_TARGETS, emptySet()) ?: return
                if (targets.isEmpty()) return

                // Per-package queries (LauncherApps.getActivityList(pkg), etc.):
                // only inject the targets that belong to that package.
                val onlyPkg = intent.`package`
                val userId = userIdFrom(param)

                val extras = ArrayList<ResolveInfo>()
                for (entry in targets) {
                    val slash = entry.indexOf('/')
                    if (slash <= 0 || slash == entry.length - 1) continue
                    val pkg = entry.substring(0, slash)
                    val activity = entry.substring(slash + 1)
                    if (onlyPkg != null && onlyPkg != pkg) continue
                    if (current.any { it.activityInfo?.packageName == pkg && it.activityInfo?.name == activity }) continue
                    buildResolveInfo(pkg, activity, userId)?.let { extras += it }
                }
                if (extras.isEmpty()) return

                param.result = ArrayList<ResolveInfo>(current.size + extras.size).apply {
                    addAll(current); addAll(extras)
                }
            } catch (t: Throwable) {
                XposedBridge.log("$TAG: hook error: $t")
            }
        }
    }

    /**
     * In every known signature (Android 9-12 PackageManagerService, 13+ ComputerEngine)
     * userId is the last int argument; flags are int or long before it, booleans after.
     */
    private fun userIdFrom(param: XC_MethodHook.MethodHookParam): Int =
        (param.args.lastOrNull { it is Int } as? Int)?.takeIf { it >= 0 } ?: 0

    private fun buildResolveInfo(pkg: String, activity: String, userId: Int): ResolveInfo? {
        return try {
            val appGlobals = XposedHelpers.findClass("android.app.AppGlobals", null)
            val ipm = XposedHelpers.callStaticMethod(appGlobals, "getPackageManager") ?: return null
            val ai = XposedHelpers.callMethod(
                ipm, "getActivityInfo", ComponentName(pkg, activity), 0, userId
            ) as? ActivityInfo ?: return null
            if (!ai.enabled || !ai.applicationInfo.enabled) return null

            ResolveInfo().apply {
                activityInfo = ai
                priority = 0
                isDefault = true
                match = 0x108000 // IntentFilter.MATCH_CATEGORY_EMPTY | MATCH_ADJUSTMENT_NORMAL
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: buildResolveInfo($pkg/$activity) failed: $t")
            null
        }
    }
}
