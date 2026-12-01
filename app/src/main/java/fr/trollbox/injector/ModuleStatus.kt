package fr.trollbox.injector

/**
 * The module's self hook (XposedHook.hookSelf) replaces isActive() to return true
 * when the framework loads the module into its own app.
 */
object ModuleStatus {
    fun isActive(): Boolean = false
}
