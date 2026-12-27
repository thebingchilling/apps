package app.quartz.bridge

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam

/** Vector's entry point. It hooks nothing: it only starts a [Responder] in each process. */
class BridgeModule : XposedModule() {
    override fun onSystemServerStarting(param: SystemServerStartingParam) =
        respond(Host.SYSTEM, param.classLoader)

    override fun onPackageReady(param: PackageReadyParam) {
        val host = when (param.packageName) {
            "com.android.phone" -> Host.PHONE
            "com.android.networkstack.tethering",
            "com.google.android.networkstack.tethering" -> Host.TETHERING
            else -> return
        }
        respond(host, param.classLoader)
    }

    private fun respond(host: Host, loader: ClassLoader) {
        try {
            Responder(host, loader) { message, error -> log(Log.INFO, TAG, "${host.key}: $message", error) }
                .start()
        } catch (error: Throwable) {
            log(Log.WARN, TAG, "${host.key}: not started", error)
        }
    }

    private companion object {
        const val TAG = "QuartzBridge"
    }
}
