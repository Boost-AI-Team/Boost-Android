package nanbin.boost.work

import android.content.Context
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nanbin.boost.data.TransferStore
import nanbin.boost.net.Retry
import nanbin.boost.net.TransferPolicy
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.DownloadTicket
import nanbin.boost.protocol.ErrorCodes
import nanbin.boost.protocol.UploadChunkResult
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * PROTOCOL 13.2: resumable download.
 *
 * The part file is the source of truth for the byte offset, the ticket is
 * renewed when it expires, and the status code decides how the response is
 * merged into the part file.
 */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : TransferWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val localId = inputData.getString(KEY_LOCAL_ID) ?: return Result.failure()
        val row = container.transferStore.download(localId) ?: return Result.failure()
        if (row.state == TransferStore.STATE_COMPLETED || row.state == TransferStore.STATE_CANCELLED) {
            return Result.success()
        }
        val record = hub(row.hubId)
        if (record == null) {
            mark(row.localId, TransferStore.STATE_PAUSED_AUTH, null)
            return Result.failure()
        }
        promoteToForeground("正在下载 " + row.name)
        return try {
            run(row, record)
        } catch (e: BoostException) {
            when {
                e.authInvalid -> {
                    mark(row.localId, TransferStore.STATE_PAUSED_AUTH, e.code)
                    Result.failure()
                }
                e.retryable -> {
                    mark(row.localId, TransferStore.STATE_RETRY_WAIT, e.code)
                    Result.retry()
                }
                else -> {
                    mark(row.localId, TransferStore.STATE_FAILED, e.code)
                    Result.failure()
                }
            }
        } catch (e: IOException) {
            mark(row.localId, TransferStore.STATE_RETRY_WAIT, ErrorCodes.CLIENT_PROTOCOL_ERROR)
            Result.retry()
        }
    }

    private suspend fun run(
        row: TransferStore.Download,
        record: nanbin.boost.security.HubRecord,
    ): Result {
        val client = client(record)
        val http = http(record)
        var current = row
        var ticket = resolveTicket(current, client)
        var restarts = 0

        while (true) {
            val part = partFile(current.localId, current.name)
            val total = ticket.size
            val actual = if (part.exists()) part.length() else 0L

            if (actual > total) {
                part.delete()
                current = update(current, bytesCommitted = 0, state = TransferStore.STATE_ACTIVE)
            } else if (actual == total) {
                return finalize(current, ticket, part)
            } else if (current.bytesCommitted != actual) {
                current = update(current, bytesCommitted = actual, state = TransferStore.STATE_ACTIVE)
            }

            val request = http.downloadRequest(ticket.contentUrl, record.token, actual)
            val response = http.transferHttp().newCall(request).execute()
            val outcome = try {
                merge(response, current, ticket, part, actual, total)
            } finally {
                response.close()
            }

            when (outcome) {
                MergeOutcome.DONE -> return finalize(current, ticket, part)
                MergeOutcome.CONTINUE -> {
                    val length = if (part.exists()) part.length() else 0L
                    if (length >= total) return finalize(current, ticket, part)
                    current = update(current, bytesCommitted = length, state = TransferStore.STATE_RETRY_WAIT)
                    return Result.retry()
                }
                MergeOutcome.RESTART -> {
                    restarts++
                    if (restarts > 2) {
                        mark(current.localId, TransferStore.STATE_FAILED, ErrorCodes.TRANSFER_SOURCE_CHANGED)
                        return Result.failure()
                    }
                    current = update(current, bytesCommitted = 0, state = TransferStore.STATE_ACTIVE)
                    ticket = resolveTicket(current, client)
                    continue
                }
                MergeOutcome.AUTH -> {
                    mark(current.localId, TransferStore.STATE_PAUSED_AUTH, ErrorCodes.AUTH_INVALID_TOKEN)
                    return Result.failure()
                }
                MergeOutcome.FAILED -> {
                    mark(current.localId, TransferStore.STATE_FAILED, lastErrorCode)
                    return Result.failure()
                }
                MergeOutcome.RETRY -> {
                    current = update(current, state = TransferStore.STATE_RETRY_WAIT, lastErrorCode = lastErrorCode)
                    return Result.retry()
                }
            }
        }
    }

    /** PROTOCOL 13.2 step 1: request or renew the ticket and align the part file. */
    private suspend fun resolveTicket(
        row: TransferStore.Download,
        client: nanbin.boost.net.BoostClient,
    ): DownloadTicket {
        val expired = row.expiresAt == null || row.expiresAt <= System.currentTimeMillis()
        if (row.transferId != null && !expired) {
            return DownloadTicket(
                transferId = row.transferId,
                rootId = row.rootId,
                path = row.path,
                name = row.name,
                size = row.totalBytes ?: 0,
                mtimeMs = 0,
                etag = row.etag,
                sha256 = row.sha256,
                expiresAt = row.expiresAt ?: 0,
                contentUrl = "/remote/transfers/" + row.transferId + "/content",
            )
        }
        val fresh = client.downloadTicket(row.rootId, row.path)
        val changed = row.etag != null && fresh.etag != null && row.etag != fresh.etag
        val sizeChanged = row.totalBytes != null && fresh.size != row.totalBytes
        val part = partFile(row.localId, row.name)
        if (changed || sizeChanged) {
            part.delete()
            update(row, bytesCommitted = 0, state = TransferStore.STATE_ACTIVE)
        } else {
            update(
                row,
                bytesCommitted = row.bytesCommitted,
                state = TransferStore.STATE_ACTIVE,
            )
        }
        update(
            row,
            transferId = fresh.transferId,
            etag = fresh.etag,
            totalBytes = fresh.size,
            sha256 = fresh.sha256,
            expiresAt = fresh.expiresAt,
            state = TransferStore.STATE_ACTIVE,
        )
        return fresh
    }

    private enum class MergeOutcome { DONE, CONTINUE, RESTART, AUTH, FAILED, RETRY }

    /** Error code of the last failed merge, reported to the UI. */
    private var lastErrorCode: String? = null

    /** PROTOCOL 13.2 step 3: the status code decides how the bytes are merged. */
    private suspend fun merge(
        response: Response,
        row: TransferStore.Download,
        ticket: DownloadTicket,
        part: File,
        offset: Long,
        total: Long,
    ): MergeOutcome {
        val errorCode = if (response.code >= 400) parseErrorCode(response) else null
        val decision = TransferPolicy.decideDownload(
            status = response.code,
            contentRange = response.header("Content-Range"),
            contentLength = response.header("Content-Length")?.toLongOrNull(),
            total = total,
            localSize = offset,
            errorCode = errorCode,
        )
        lastErrorCode = decision.errorCode
        return when (decision.action) {
            TransferPolicy.Download.APPEND -> {
                writeBody(response, part, offset)
                MergeOutcome.CONTINUE
            }
            TransferPolicy.Download.OVERWRITE -> {
                writeBody(response, part, 0L)
                MergeOutcome.CONTINUE
            }
            TransferPolicy.Download.COMPLETE -> MergeOutcome.DONE
            TransferPolicy.Download.RESET -> {
                part.delete()
                MergeOutcome.RESTART
            }
            TransferPolicy.Download.AUTH -> MergeOutcome.AUTH
            TransferPolicy.Download.RETRY -> MergeOutcome.RETRY
            TransferPolicy.Download.FAIL -> MergeOutcome.FAILED
        }
    }

    private suspend fun writeBody(response: Response, part: File, offset: Long) = withContext(Dispatchers.IO) {
        val body = response.body ?: throw IOException("空响应体")
        RandomAccessFile(part, "rw").use { raf ->
            raf.setLength(offset)
            raf.seek(offset)
            val source = body.source()
            val buffer = ByteArray(64 * 1024)
            var written = 0L
            var lastFlush = System.currentTimeMillis()
            while (true) {
                val read = source.read(buffer)
                if (read <= 0) break
                raf.write(buffer, 0, read)
                written += read
                if (written - lastFlush > 1024 * 1024 || System.currentTimeMillis() - lastFlush > 1000) {
                    raf.fd.sync()
                    lastFlush = System.currentTimeMillis()
                }
            }
            raf.fd.sync()
        }
    }

    private fun parseErrorCode(response: Response): String {
        val body = response.body?.string().orEmpty()
        return try {
            nanbin.boost.protocol.BoostJson.instance
                .decodeFromString(nanbin.boost.protocol.ErrEnvelope.serializer(), body).error.code
        } catch (e: Exception) {
            ErrorCodes.CLIENT_PROTOCOL_ERROR
        }
    }

    /** PROTOCOL 13.2 step 4: verify the length and the checksum, then rename. */
    private suspend fun finalize(
        row: TransferStore.Download,
        ticket: DownloadTicket,
        part: File,
    ): Result {
        val expected = ticket.size
        val actual = if (part.exists()) part.length() else 0L
        if (actual != expected) {
            mark(row.localId, TransferStore.STATE_FAILED, ErrorCodes.DOWNLOAD_INTEGRITY_FAILED)
            return Result.failure()
        }
        val expectedHash = ticket.sha256
        if (!expectedHash.isNullOrBlank()) {
            val actualHash = sha256(part)
            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                part.delete()
                mark(row.localId, TransferStore.STATE_FAILED, ErrorCodes.DOWNLOAD_INTEGRITY_FAILED)
                return Result.failure()
            }
        }
        val destination = row.destUri
        if (destination != null && destination.startsWith("downloads:")) {
            return finalizeToDownloads(row, part, expected)
        }
        val target = finalFile(row.localId, row.name)
        if (!part.renameTo(target)) {
            mark(row.localId, TransferStore.STATE_FAILED, ErrorCodes.DOWNLOAD_INTEGRITY_FAILED)
            return Result.failure()
        }
        update(row, state = TransferStore.STATE_COMPLETED, bytesCommitted = expected, destUri = target.absolutePath)
        return Result.success()
    }

    /**
     * Direct received files go to the public Downloads collection by default,
     * optionally under the sender's relative directory (still inside Downloads).
     */
    private fun finalizeToDownloads(
        row: TransferStore.Download,
        part: File,
        expected: Long,
    ): Result {
        val relativeDir = row.destUri.orEmpty().removePrefix("downloads:")
            .replace('\\', '/').split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = applicationContext.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, row.name)
                    put(MediaStore.Downloads.MIME_TYPE, mimeTypeOf(row.name))
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + if (relativeDir.isBlank()) "" else "/$relativeDir",
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("unable to create Downloads entry")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        part.inputStream().use { input -> input.copyTo(out) }
                    } ?: throw IOException("unable to open Downloads output")
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    part.delete()
                    update(row, state = TransferStore.STATE_COMPLETED, bytesCommitted = expected, destUri = uri.toString())
                    return Result.success()
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
            }
            @Suppress("DEPRECATION")
            val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dir = if (relativeDir.isBlank()) base else File(base, relativeDir)
            if (!dir.exists()) dir.mkdirs()
            var target = File(dir, row.name)
            var n = 1
            while (target.exists()) {
                val dot = row.name.lastIndexOf('.')
                val stem = if (dot > 0) row.name.substring(0, dot) else row.name
                val ext = if (dot > 0) row.name.substring(dot) else ""
                target = File(dir, "$stem ($n)$ext")
                n++
            }
            part.copyTo(target, overwrite = false)
            part.delete()
            update(row, state = TransferStore.STATE_COMPLETED, bytesCommitted = expected, destUri = target.absolutePath)
            return Result.success()
        } catch (e: Exception) {
            mark(row.localId, TransferStore.STATE_FAILED, ErrorCodes.DOWNLOAD_INTEGRITY_FAILED)
            return Result.failure()
        }
    }

    private fun mimeTypeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private fun update(
        row: TransferStore.Download,
        bytesCommitted: Long = row.bytesCommitted,
        state: String = row.state,
        lastErrorCode: String? = row.lastErrorCode,
        transferId: String? = row.transferId,
        etag: String? = row.etag,
        totalBytes: Long? = row.totalBytes,
        sha256: String? = row.sha256,
        expiresAt: Long? = row.expiresAt,
        destUri: String? = row.destUri,
    ): TransferStore.Download {
        val updated = row.copy(
            bytesCommitted = bytesCommitted,
            state = state,
            lastErrorCode = lastErrorCode,
            transferId = transferId,
            etag = etag,
            totalBytes = totalBytes,
            sha256 = sha256,
            expiresAt = expiresAt,
            destUri = destUri,
            updatedAt = System.currentTimeMillis(),
        )
        container.transferStore.saveDownload(updated)
        return updated
    }

    private fun mark(localId: String, state: String, code: String?) {
        val row = container.transferStore.download(localId) ?: return
        container.transferStore.saveDownload(
            row.copy(state = state, lastErrorCode = code, updatedAt = System.currentTimeMillis()),
        )
    }
}
