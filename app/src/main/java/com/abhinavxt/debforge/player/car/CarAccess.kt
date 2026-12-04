package com.abhinavxt.debforge.player.car

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import androidx.media3.session.MediaSession

/** Who may browse the library and start items by id; everyone else gets transport controls only. */
object CarAccess {
    private const val ANDROID_AUTO = "com.google.android.projection.gearhead"

    /** SHA-256 of Android Auto's release certificates (the list in Google's UAMP sample). */
    private val ANDROID_AUTO_CERTS = listOf(
        "fdb00c43dbde8b51cb312aa81d3b5fa17713adb94b28f598d77f8eb89daceedf",
        "1ca8dcc0bed3cbd872d2cb791200c0292ca9975768a82d676b8b424fb65b5295"
    )

    fun mayBrowse(context: Context, c: MediaSession.ControllerInfo): Boolean {
        val pm = context.packageManager
        // The package name is the caller's claim on some paths; the uid is not.
        val uid = runCatching { pm.getPackageUid(c.packageName, 0) }.getOrNull()
        return browseAllowed(
            own = c.uid == Process.myUid(), packageName = c.packageName, trusted = c.isTrusted,
            packageUid = uid, callerUid = c.uid
        ) { c.packageName == ANDROID_AUTO && ANDROID_AUTO_CERTS.any { pm.hasSigningCertificate(ANDROID_AUTO, it.hexBytes(), PackageManager.CERT_INPUT_SHA256) } }
    }

    /**
     * [packageUid] is null when that package is not visible to us. System UI is refused although it is trusted: it
     * browses every media service to offer "resume" in the shade, which would change the phone with no car about.
     */
    internal fun browseAllowed(
        own: Boolean, packageName: String, trusted: Boolean, packageUid: Int?, callerUid: Int, knownCar: () -> Boolean
    ): Boolean = when {
        own -> true
        packageName == "com.android.systemui" -> false
        packageUid != null && packageUid != callerUid -> false
        trusted -> true // also notification-listener apps and Bluetooth, which System UI-style browsing needs
        else -> packageUid == callerUid && knownCar()
    }

    internal fun String.hexBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
