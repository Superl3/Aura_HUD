package io.github.superl3.aurahud.systemcontrol

import android.content.Context
import android.media.AudioManager
import android.media.AudioAttributes
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Does not launch permissions screens, change automatic brightness, or acquire XR/media resources. */
class AndroidSystemControl(context: Context) : SystemControlBackend {
    private val appContext = context.applicationContext
    private val audio get() = appContext.getSystemService(AudioManager::class.java)
    private val power get() = appContext.getSystemService(PowerManager::class.java)
    private val resolver get() = appContext.contentResolver

    override suspend fun snapshot() = withContext(Dispatchers.IO) {
        val volume = audio?.let {
            MediaVolume(it.getStreamVolume(AudioManager.STREAM_MUSIC),
                it.getStreamMinVolume(AudioManager.STREAM_MUSIC),
                it.getStreamMaxVolume(AudioManager.STREAM_MUSIC), it.isVolumeFixed,
                it.isStreamMute(AudioManager.STREAM_MUSIC), expectedMediaOutputs(it))
        }
        val level = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        val mode = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)
        val brightness = if (level in 0..255 && mode in 0..1)
            ScreenBrightness(level, mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
                Settings.System.canWrite(appContext)) else null
        SystemSnapshot(volume, brightness, power?.currentThermalStatus)
    }

    private fun expectedMediaOutputs(manager: AudioManager): List<MediaOutputDevice>? {
        return try {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            manager.getAudioDevicesForAttributes(attributes)
                .map { MediaOutputDevice(it.id, it.type) }.distinct()
                .sortedWith(compareBy(MediaOutputDevice::id, MediaOutputDevice::type)).takeIf { it.isNotEmpty() }
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        }
    }

    override suspend fun setMediaVolume(index: Int) {
        withContext(Dispatchers.IO) {
            val manager = audio ?: error("Audio service absent")
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
        }
    }

    override suspend fun setBrightness(level: Int): Boolean = withContext(Dispatchers.IO) {
        if (level !in 1..255 || !Settings.System.canWrite(appContext)) throw SecurityException("Settings access required")
        if (Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1) !=
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) return@withContext false
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, level)
    }

    override suspend fun launch(app: ApprovedApp): Boolean = withContext(Dispatchers.Main.immediate) {
        // M3 must authorize only in a foreground, deliberate navigation context.
        val intent = appContext.packageManager.getLaunchIntentForPackage(app.packageName)
            ?: return@withContext false
        appContext.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }
}
