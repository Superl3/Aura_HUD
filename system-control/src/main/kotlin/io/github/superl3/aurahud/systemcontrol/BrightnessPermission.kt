package io.github.superl3.aurahud.systemcontrol

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** For the local, deliberate settings UI only; never expose this as an AI tool. */
object BrightnessPermission {
    fun isGranted(context: Context): Boolean = Settings.System.canWrite(context)

    fun userSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.fromParts("package", context.packageName, null))
}
