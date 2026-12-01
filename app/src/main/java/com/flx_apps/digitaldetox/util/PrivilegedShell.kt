package com.flx_apps.digitaldetox.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.flx_apps.digitaldetox.R

/**
 * Whether DetoxDroid holds WRITE_SECURE_SETTINGS. Only adb or Shizuku can grant it, see
 * [PrivilegedShell.grantWriteSecureSettings].
 */
fun Context.hasWriteSecureSettings(): Boolean =
    checkCallingOrSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

/** Runs privileged shell commands through Shizuku, DetoxDroid's only way to run them by itself. */
object PrivilegedShell {
    /**
     * Runs [command] through Shizuku, which may first ask the user to let DetoxDroid use it.
     * [onDone] learns whether it worked, on the main thread.
     */
    fun runViaShizuku(command: String, onDone: (Boolean) -> Unit) {
        ShizukuUtils.executeCommand(command) { success, _ -> onDone(success) }
    }

    /** Grants DetoxDroid WRITE_SECURE_SETTINGS through Shizuku. */
    fun grantWriteSecureSettings(context: Context, onDone: (Boolean) -> Unit) {
        val command = context.getString(R.string.rootCommand_grantWriteSecuritySettingsPermission)
        runViaShizuku(command, onDone)
    }
}
