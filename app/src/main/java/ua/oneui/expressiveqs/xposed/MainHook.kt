package ua.oneui.expressiveqs.xposed

import android.os.Build
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import ua.oneui.expressiveqs.config.ExpressiveConfig

class MainHook : XposedModule() {

    private var hookedSystemUi = false

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        Api102Runtime.xposed = this
        runCatching {
            val remotePrefs = getRemotePreferences(ExpressiveConfig.PREFS_GROUP)
            ExpressiveConfig.bindRemotePreferences(remotePrefs)
        }.onFailure {
            Api102Runtime.error("getRemotePreferences", it)
        }
        Api102Runtime.log("Loaded v4.1.1-pixel (API 102) in ${param.processName} (SDK=${Build.VERSION.SDK_INT})")
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != SYSTEM_UI_PACKAGE) return
        if (hookedSystemUi) return
        hookedSystemUi = true

        OneUiTileBridge.install(param.classLoader)
        OneUi9ComposeOverlayHook.install(param.classLoader)
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        OneUi9ComposeOverlayHook.detachAndCleanup()
        runCatching { Api102Runtime.bgExecutor.shutdownNow() }
        return true
    }

    companion object {
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    }
}
