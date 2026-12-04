package io.github.superl3.aurahud.utility

import android.content.Context
import android.os.BatteryManager
import android.os.SystemClock
import android.util.AtomicFile
import io.github.superl3.aurahud.contract.DataOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/** Wall time is for display; elapsed time is only for intervals. */
interface UtilityEnvironment {
    val origin: DataOrigin
    fun wallMillis(): Long
    fun elapsedMillis(): Long
    fun batteryPercent(): Int?
}

class AndroidUtilityEnvironment(context: Context) : UtilityEnvironment {
    private val app = context.applicationContext
    override val origin = DataOrigin.DEVICE
    override fun wallMillis() = System.currentTimeMillis()
    override fun elapsedMillis() = SystemClock.elapsedRealtime()
    override fun batteryPercent(): Int? = try {
        app.getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }
    } catch (_: RuntimeException) {
        null
    }
}

/** Explicit load/save only. A missing memo is an empty string, a failed read throws. */
interface MemoStore {
    val origin: DataOrigin
    suspend fun load(): String
    suspend fun save(text: String)
}

/** One atomic UTF-8 memo in app-private no-backup storage. No permission or cloud sync. */
class AndroidMemoStore(context: Context) : MemoStore {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "aurahud-utility-memo.txt"))
    override val origin = DataOrigin.DEVICE

    override suspend fun load(): String = withContext(Dispatchers.IO) {
        try {
            file.readFully().decodeToString(throwOnInvalidSequence = true)
        } catch (missing: FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            ""
        }
    }

    override suspend fun save(text: String) {
        require(text.length <= UtilityText.MAX_TEXT_LENGTH)
        withContext(Dispatchers.IO) {
            val output = file.startWrite()
            try {
                output.write(text.encodeToByteArray())
                file.finishWrite(output)
            } catch (failure: Exception) {
                file.failWrite(output)
                throw failure
            }
        }
    }
}

/** Test/demo only; never installed by the production factory. */
class InMemoryMemoStore(initial: String = "") : MemoStore {
    override val origin = DataOrigin.MOCK
    private var text = initial
    override suspend fun load() = text
    override suspend fun save(text: String) {
        require(text.length <= UtilityText.MAX_TEXT_LENGTH)
        this.text = text
    }
}
