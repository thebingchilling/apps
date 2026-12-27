package app.quartz.bridge

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import java.io.File
import java.lang.reflect.Executable
import java.util.concurrent.atomic.AtomicBoolean

/** Vector's entry point: one feature in each of two processes, neither needing the other. */
class BridgeModule : XposedModule() {
    private var process: String? = null
    private val hotspotStarted = AtomicBoolean()

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        process = param.processName
    }

    override fun onSystemServerStarting(param: SystemServerStartingParam) =
        start(Feature.MOCK_MARK, { File("/data/system") }) { guard, _ ->
            val hook = MockMarkHook(guard)
            install(mapOf(hook.target to hook))
            null
        }

    override fun onPackageReady(param: PackageReadyParam) {
        val app = param.applicationInfo
        // Another process can load this package too, without being the one that runs it.
        if (param.packageName !in Ping.TETHERING || app.processName != process) return
        // Vector calls this again for every new view of the package, some of them without its code.
        if (!HotspotHook.isIn(param.classLoader) || !hotspotStarted.compareAndSet(false, true)) return
        start(Feature.HOTSPOT, { File(app.deviceProtectedDataDir) }) { guard, worker ->
            val hook = HotspotHook(param.classLoader, guard, worker, ::report)
            install(hook.hooks)
            hook::watch
        }
    }

    /** [install] puts the hooks in and returns what else to start once Android is up. */
    private fun start(
        feature: Feature,
        directory: () -> File,
        install: (Guard, Handler) -> ((Context) -> Unit)?,
    ) = quietly {
        val worker = Handler(HandlerThread("QuartzBridge").apply { start() }.looper)
        var onReady: ((Context) -> Unit)? = null
        val state = try {
            val guard = Guard(File(directory(), "quartz_bridge"), Guard.bootId(), worker)
            if (guard.crashedThisBoot()) {
                State.CRASHED
            } else {
                guard.arm()
                onReady = install(guard, worker)
                State.ON
            }
        } catch (error: ReflectiveOperationException) {
            report("${feature.key}: not in this Android, $error")
            State.UNSUPPORTED
        } catch (error: Throwable) {
            report("${feature.key}: failed, $error")
            State.FAILED
        }
        report("${feature.key}: $state")
        Responder(feature, state, worker, ::report, onReady).start()
    }

    /** All of them or none. */
    private fun install(hooks: Map<Executable, XposedInterface.Hooker>) {
        val installed = mutableListOf<XposedInterface.HookHandle>()
        try {
            hooks.forEach { (target, hooker) ->
                installed += hook(target)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(hooker)
            }
        } catch (error: Throwable) {
            installed.forEach { quietly { it.unhook() } }
            throw error
        }
    }

    private fun report(message: String) = quietly { log(Log.INFO, "QuartzBridge", message) }
}
