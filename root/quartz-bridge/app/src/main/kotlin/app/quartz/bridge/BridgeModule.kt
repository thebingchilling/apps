package app.quartz.bridge

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam

/** Vector's entry point. It hooks nothing: it only starts a [Responder] in each process. */
class BridgeModule : XposedModule() {
    private var process: String? = null

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        process = param.processName
    }

    override fun onSystemServerStarting(param: SystemServerStartingParam) =
        respond(Host.SYSTEM, param.classLoader)

    override fun onPackageReady(param: PackageReadyParam) {
        val host = when (param.packageName) {
            "com.android.phone" -> Host.PHONE
            "com.android.networkstack.tethering",
            "com.google.android.networkstack.tethering" -> Host.TETHERING
            else -> return
        }
        // Another process can load these packages too, without being the one that runs them.
        if (param.applicationInfo.processName != process) return
        respond(host, param.classLoader)
    }

    private fun respond(host: Host, loader: ClassLoader) {
        try {
            Responder(host, loader) { report("${host.key}: $it") }.start()
        } catch (error: Throwable) {
            report("${host.key}: not started, $error")
        }
    }

    // Called from catch blocks inside Android's processes, where a throw would end the process.
    private fun report(message: String) {
        try {
            log(Log.INFO, TAG, message)
        } catch (_: Throwable) {
        }
    }

    private companion object {
        const val TAG = "QuartzBridge"
    }
}
