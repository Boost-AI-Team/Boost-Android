package nanbin.boost.work

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import nanbin.boost.BoostApp
import nanbin.boost.net.BoostClient
import nanbin.boost.net.BoostHttp
import nanbin.boost.protocol.BoostException
import nanbin.boost.security.HubRecord
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Shared helpers for both transfer workers. */
abstract class TransferWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    protected val container get() = (applicationContext as BoostApp).container

    /** The paired hub of this transfer, or null when the phone lost the pairing. */
    protected fun hub(hubId: String): HubRecord? = container.secureStore.hub(hubId)

    protected fun client(record: HubRecord): BoostClient = container.clientFor(record)

    protected fun http(record: HubRecord): BoostHttp = container.httpFor(record)

    /** PROTOCOL 13.2: the part file lives next to the final file. */
    protected fun partFile(localId: String, name: String): File {
        val dir = File(applicationContext.filesDir, "transfers/" + localId)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, name + ".part")
    }

    protected fun finalFile(localId: String, name: String): File {
        val dir = File(applicationContext.filesDir, "transfers/" + localId)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, name)
    }

    protected fun sha256(file: File): String? {
        if (!file.exists()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    protected fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes)
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    protected fun readChunk(input: InputStream, offset: Long, length: Int): ByteArray {
        var skipped = 0L
        val scratch = ByteArray(64 * 1024)
        while (skipped < offset) {
            val toRead = minOf((offset - skipped), scratch.size.toLong()).toInt()
            val read = input.read(scratch, 0, toRead)
            if (read <= 0) break
            skipped += read
        }
        val out = ByteArray(length)
        var filled = 0
        while (filled < length) {
            val read = input.read(out, filled, length - filled)
            if (read <= 0) break
            filled += read
        }
        if (filled < length) throw java.io.IOException("源文件比预期短")
        return out
    }

    /** Android 14 requires a foreground notification for long running transfers. */
    protected suspend fun promoteToForeground(title: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val manager = NotificationManagerCompat.from(applicationContext)
            val channel = android.app.NotificationChannel(
                CHANNEL_ID,
                "文件传输",
                android.app.NotificationManager.IMPORTANCE_LOW,
            )
            manager.createNotificationChannel(channel)
            val notification = androidx.core.app.NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setContentTitle(title)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .build()
            setForeground(androidx.work.ForegroundInfo(FOREGROUND_ID, notification))
        } catch (e: Exception) {
            // A missing notification permission must not break the transfer.
        }
    }

    protected fun errorCode(error: Throwable): String =
        if (error is BoostException) error.code else nanbin.boost.protocol.ErrorCodes.CLIENT_PROTOCOL_ERROR

    companion object {
        const val FOREGROUND_ID = 4711
        const val CHANNEL_ID = "boost_transfers"
        const val KEY_LOCAL_ID = "localId"
    }
}
