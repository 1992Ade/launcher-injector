package fr.trollbox.injector

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File

/**
 * UI for picking (package, activity) pairs to inject as LAUNCHER entries.
 *
 * Config is stored in a SharedPreferences file that we make world-readable so
 * XSharedPreferences inside system_server can read it back. On modern Android,
 * MODE_WORLD_READABLE throws a SecurityException via StrictMode VM policy; we
 * try the flag first, then fall back to a manual chmod of the prefs file.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var status: TextView
    private lateinit var listView: ListView
    private lateinit var emptyText: TextView
    private var frameworkActive = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = openWorldReadablePrefs(XposedHook.PREFS_NAME)

        listView = findViewById(R.id.list)
        emptyText = findViewById(R.id.empty)
        val addButton = findViewById<Button>(R.id.add)
        status = findViewById(R.id.status)

        addButton.setOnClickListener { showAppPicker() }
        refreshList()
    }

    override fun onResume() {
        super.onResume()
        refreshList()
    }

    private fun refreshStatus() {
        status.text = getString(
            if (ModuleStatus.isActive() && frameworkActive) R.string.status_active
            else R.string.status_inactive
        )
    }

    /**
     * Self-test: ask the package manager the same question a launcher asks. If the
     * system_server hook works, the injected activities are in the answer right away
     * (no reboot needed for this check; the launcher itself may need one).
     */
    private fun visibleToLaunchers(): Set<String> = try {
        val query = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        packageManager.queryIntentActivities(query, PackageManager.MATCH_ALL)
            .mapNotNull { it.activityInfo?.let { ai -> "${ai.packageName}/${ai.name}" } }
            .toSet()
    } catch (_: Throwable) {
        emptySet()
    }

    // --- Prefs ----------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun openWorldReadablePrefs(name: String): SharedPreferences {
        val p = try {
            getSharedPreferences(name, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            // LSPosed/Vector only allow MODE_WORLD_READABLE when the module is enabled:
            // otherwise system_server could never read this file.
            frameworkActive = false
            getSharedPreferences(name, Context.MODE_PRIVATE)
        }
        // Make sure the file is touched, then try to chmod it readable to all.
        // XSharedPreferences reads the file directly, so we only need "others"
        // read on both the file and its parent dirs.
        p.edit().putLong("_touch", System.currentTimeMillis()).apply()
        try {
            val prefsFile = File(dataDir, "shared_prefs/$name.xml")
            prefsFile.setReadable(true, false)
            File(dataDir, "shared_prefs").setExecutable(true, false)
            dataDir.setExecutable(true, false)
        } catch (_: Throwable) { /* best effort */ }
        return p
    }

    // --- List -----------------------------------------------------------------

    private fun currentTargets(): List<String> =
        (prefs.getStringSet(XposedHook.KEY_TARGETS, emptySet()) ?: emptySet())
            .toList()
            .sorted()

    private fun saveTargets(targets: Set<String>) {
        prefs.edit().putStringSet(XposedHook.KEY_TARGETS, targets).commit()
        // Re-chmod after each write (apply() rewrites the file).
        try {
            File(dataDir, "shared_prefs/${XposedHook.PREFS_NAME}.xml")
                .setReadable(true, false)
        } catch (_: Throwable) {}
    }

    private fun refreshList() {
        refreshStatus()
        val items = currentTargets()
        val visible = visibleToLaunchers()
        emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        val displayed = items.map { entry ->
            val slash = entry.indexOf('/')
            if (slash <= 0) entry
            else {
                val pkg = entry.substring(0, slash)
                val activity = entry.substring(slash + 1)
                val label = try {
                    val ai = packageManager.getApplicationInfo(pkg, 0)
                    packageManager.getApplicationLabel(ai).toString()
                } catch (_: Throwable) {
                    pkg
                }
                val check = getString(if (entry in visible) R.string.entry_ok else R.string.entry_missing)
                "$label\n$activity\n$check"
            }
        }

        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, displayed)
        listView.adapter = adapter
        listView.setOnItemLongClickListener { _, _, pos, _ ->
            val entry = items[pos]
            AlertDialog.Builder(this)
                .setTitle(R.string.remove_title)
                .setMessage(entry)
                .setPositiveButton(R.string.remove) { _, _ ->
                    val set = (prefs.getStringSet(XposedHook.KEY_TARGETS, emptySet())
                        ?: emptySet()).toMutableSet()
                    set.remove(entry)
                    saveTargets(set)
                    refreshList()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
    }

    // --- Pickers --------------------------------------------------------------

    private data class AppEntry(val label: String, val pkg: String, val isSystem: Boolean) {
        override fun toString(): String =
            (if (isSystem) "⚙  " else "    ") + label + "\n" + pkg
    }

    private fun showAppPicker() {
        val pm = packageManager
        val apps = pm.getInstalledApplications(0)
            .map {
                AppEntry(
                    label = pm.getApplicationLabel(it).toString(),
                    pkg = it.packageName,
                    isSystem = (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                )
            }
            .sortedWith(compareByDescending<AppEntry> { it.isSystem }.thenBy { it.label.lowercase() })

        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, apps)
        AlertDialog.Builder(this)
            .setTitle(R.string.pick_app)
            .setAdapter(adapter) { _, which ->
                showActivityPicker(apps[which])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showActivityPicker(app: AppEntry) {
        val pm = packageManager
        val info = try {
            pm.getPackageInfo(app.pkg, PackageManager.GET_ACTIVITIES)
        } catch (t: Throwable) {
            Toast.makeText(this, getString(R.string.read_failed, app.pkg), Toast.LENGTH_LONG).show()
            return
        }
        val activities: Array<ActivityInfo> = info.activities ?: emptyArray()
        if (activities.isEmpty()) {
            Toast.makeText(this, R.string.no_activities, Toast.LENGTH_LONG).show()
            return
        }

        val labels = activities.map {
            val short = it.name.removePrefix(app.pkg)
            val exportedTag = getString(if (it.exported) R.string.exported else R.string.not_exported)
            "$short\n$exportedTag"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.pick_activity)
            .setItems(labels) { _, which ->
                val chosen = activities[which]
                if (!chosen.exported) {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.warn_title)
                        .setMessage(R.string.warn_not_exported)
                        .setPositiveButton(R.string.add_anyway) { _, _ ->
                            addTarget(app.pkg, chosen.name)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    addTarget(app.pkg, chosen.name)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun addTarget(pkg: String, activity: String) {
        val set = (prefs.getStringSet(XposedHook.KEY_TARGETS, emptySet())
            ?: emptySet()).toMutableSet()
        set.add("$pkg/$activity")
        saveTargets(set)
        refreshList()
        listView.postDelayed({ refreshList() }, 1500)
        Toast.makeText(this, R.string.added_reboot, Toast.LENGTH_LONG).show()
    }
}
