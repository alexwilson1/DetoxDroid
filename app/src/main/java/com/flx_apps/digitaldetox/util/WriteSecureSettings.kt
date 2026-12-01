package com.flx_apps.digitaldetox.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

/** Whether DetoxDroid holds WRITE_SECURE_SETTINGS. Only adb can grant it. */
fun Context.hasWriteSecureSettings(): Boolean =
    checkCallingOrSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED
