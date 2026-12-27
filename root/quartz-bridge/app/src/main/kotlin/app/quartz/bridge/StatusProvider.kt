package app.quartz.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle

/** Quartz's way in: `call("status")`. */
class StatusProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context ?: return null
        val caller = callingPackage
        if (caller !in QUARTZ || !context.packageManager.hasSigningCertificate(
                caller!!, QUARTZ_CERTIFICATE.hexToBytes(), PackageManager.CERT_INPUT_SHA256,
            )
        ) {
            throw SecurityException("Only Quartz may use this")
        }
        if (method != "status") return null
        val identity = clearCallingIdentity()
        val status = try {
            Status(Ping.ask(context))
        } finally {
            restoreCallingIdentity(identity)
        }
        return Bundle().apply {
            putInt("protocol", Status.PROTOCOL)
            putString("version", BuildConfig.VERSION_NAME)
            putBoolean("active", status.active)
            Feature.entries.forEach { feature ->
                putBundle(feature.key, Bundle().apply {
                    Check.entries.filter { it.feature == feature }.forEach { check ->
                        putStringArrayList(check.key, status.missing(check)?.let { ArrayList(it) })
                    }
                })
            }
        }
    }

    private fun String.hexToBytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?,
    ) = null

    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    private companion object {
        val QUARTZ = setOf("app.quartz", "app.quartz.dev")

        // Quartz's signing key is public in its repository, so this stops mix-ups, not a
        // deliberate forgery. Quartz needs a private key before anything here takes commands.
        const val QUARTZ_CERTIFICATE =
            "6d4d6bd20889108790254322" + "04f89fc442a5044e23ddb44bbec10a316d3a53fc"
    }
}
