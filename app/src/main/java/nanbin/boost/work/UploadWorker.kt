package nanbin.boost.work

import android.content.Context
import android.net.Uri
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nanbin.boost.data.TransferStore
import nanbin.boost.net.BoostClient
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.ErrorCodes
import nanbin.boost.protocol.UploadChunkResult
import nanbin.boost.protocol.UploadDescriptor
import nanbin.boost.security.HubRecord
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/**
 * PROTOCOL 13.3: resumable chunked upload.
 *
 * The confirmed offset in the database is the only thing that decides where
 * the next chunk starts, and it is written back before the next chunk is
 * sent. The server offset is authoritative and is re-read whenever the
 * client and the server disagree.
 */
class UploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : TransferWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val localId = inputData.getString(KEY_LOCAL_ID) ?: return Result.failure()
        val row = container.transferStore.upload(localId) ?: return Result.failure()
        if (row.state == TransferStore.UPLOAD_COMPLETED || row.state == TransferStore.UPLOAD_CANCELLED) {
            return Result.success()
        }
        val record = hub(row.hubId)
        if (record == null) {
            mark(row.localId, TransferStore.UPLOAD_PAUSED_AUTH, ErrorCodes.AUTH_INVALID_TOKEN)
            return Result.failure()
        }
        promoteToForeground("正在上传 " + row.targetPath)
        return try {
            run(row, record)
        } catch (e: BoostException) {
            when {
                e.authInvalid -> {
                    mark(row.localId, TransferStore.UPLOAD_PAUSED_AUTH, e.code)
                    Result.failure()
                }
                e.retryable -> {
                    mark(row.localId, TransferStore.UPLOAD_RETRY_WAIT, e.code)
                    Result.retry()
                }
                else -> {
                    mark(row.localId, TransferStore.UPLOAD_FAILED, e.code)
                    Result.failure()
                }
            }
        } catch (e: IOException) {
            mark(row.localId, TransferStore.UPLOAD_RETRY_WAIT, ErrorCodes.CLIENT_PROTOCOL_ERROR)
            Result.retry()
        }
    }

    private suspend fun run(row: TransferStore.Upload, record: HubRecord): Result {
        val client = client(record)
        val http = http(record)
        var current = row

        // Step 1: begin or recover the upload session.
        if (current.transferId == null || current.state == TransferStore.UPLOAD_NEW) {
            val descriptor = client.uploadBegin(
                clientUploadId = current.clientUploadId,
                rootId = current.rootId,
                path = current.targetPath,
                size = current.size,
                sha256 = current.sha256,
                conflictPolicy = current.conflictPolicy,
            )
            current = update(
                current,
                transferId = descriptor.transferId,
                chunkSize = descriptor.chunkSize.coerceAtLeast(1),
                maxChunkBytes = descriptor.maxChunkBytes,
                confirmedOffset = descriptor.offset,
                state = TransferStore.UPLOAD_ACTIVE,
            )
            if (descriptor.state == "completed") {
                mark(current.localId, TransferStore.UPLOAD_COMPLETED, null)
                return Result.success()
            }
        } else {
            try {
                val recoveryId = current.transferId ?: return restart(current)
                val status = client.uploadStatus(recoveryId)
                current = update(
                    current,
                    confirmedOffset = status.offset,
                    chunkSize = status.chunkSize.coerceAtLeast(1),
                    maxChunkBytes = status.maxChunkBytes,
                )
                if (status.state == "completed") {
                    mark(current.localId, TransferStore.UPLOAD_COMPLETED, null)
                    return Result.success()
                }
                if (status.state == "expired") {
                    return restart(current)
                }
            } catch (e: BoostException) {
                if (e.code == ErrorCodes.TRANSFER_EXPIRED || e.code == ErrorCodes.TRANSFER_NOT_FOUND) {
                    return restart(current)
                }
                throw e
            }
        }

        // Step 2: send the remaining chunks.
        val source = openSource(current.sourceUri) ?: run {
            mark(current.localId, TransferStore.UPLOAD_FAILED, ErrorCodes.UPLOAD_SOURCE_CHANGED)
            return Result.failure()
        }
        source.use { input ->
            val size = sourceSize(current.sourceUri)
            if (size != null && size != current.size) {
                mark(current.localId, TransferStore.UPLOAD_FAILED, ErrorCodes.UPLOAD_SOURCE_CHANGED)
                return Result.failure()
            }
            skipFully(input, current.confirmedOffset)
            var mismatch = 0
            var checksumRetry = 0

            while (current.confirmedOffset < current.size) {
                val chunkLength = minOf(current.chunkSize, current.size - current.confirmedOffset).toInt()
                val bytes = readChunk(input, 0L, chunkLength)
                val chunkHash = sha256(bytes)
                val start = current.confirmedOffset
                val end = start + chunkLength - 1
                val request = http.uploadChunkRequest(
                    transferId = current.transferId ?: return Result.failure(),
                    start = start,
                    end = end,
                    total = current.size,
                    bytes = bytes,
                    token = record.token,
                    chunkSha256 = chunkHash,
                )
                val response = http.transferHttp().newCall(request).execute()
                val status = response.code
                val errorCode = if (status >= 400) parseErrorCode(response) else null
                val body = if (status == 200) response.body?.string().orEmpty() else ""
                response.close()

                when (status) {
                    200 -> {
                        val result = decodeChunkResult(body) ?: run {
                            mark(current.localId, TransferStore.UPLOAD_FAILED, ErrorCodes.CLIENT_PROTOCOL_ERROR)
                            return Result.failure()
                        }
                        if (result.offset != start + chunkLength) {
                            mark(current.localId, TransferStore.UPLOAD_FAILED, ErrorCodes.TRANSFER_OFFSET_MISMATCH)
                            return Result.failure()
                        }
                        // The confirmed offset is written back before the next chunk is sent.
                        current = update(
                            current,
                            confirmedOffset = result.offset,
                            state = TransferStore.UPLOAD_ACTIVE,
                        )
                        checksumRetry = 0
                    }
                    409 -> {
                        if (errorCode == ErrorCodes.TRANSFER_OFFSET_MISMATCH) {
                            mismatch++
                            if (mismatch > 3) {
                                mark(current.localId, TransferStore.UPLOAD_FAILED, ErrorCodes.TRANSFER_OFFSET_MISMATCH)
                                return Result.failure()
                            }
                            val status2 = client.uploadStatus(current.transferId ?: return Result.failure())
                            current = update(current, confirmedOffset = status2.offset)
                            if (status2.state == "completed") {
                                mark(current.localId, TransferStore.UPLOAD_COMPLETED, null)
                                return Result.success()
                            }
                            if (status2.state == "received") break
                            return Result.retry()
                        }
                        if (errorCode == ErrorCodes.TRANSFER_CHECKSUM_MISMATCH) {
                            checksumRetry++
                            if (checksumRetry > 1) {
                                mark(current.localId, TransferStore.UPLOAD_FAILED, errorCode)
                                return Result.failure()
                            }
                            return Result.retry()
                        }
                        mark(current.localId, TransferStore.UPLOAD_FAILED, errorCode)
                        return Result.failure()
                    }
                    410 -> return restart(current)
                    401 -> {
                        mark(current.localId, TransferStore.UPLOAD_PAUSED_AUTH, ErrorCodes.AUTH_INVALID_TOKEN)
                        return Result.failure()
                    }
                    408, 429, 500, 502, 503, 504 -> {
                        mark(current.localId, TransferStore.UPLOAD_RETRY_WAIT, errorCode)
                        return Result.retry()
                    }
                    404 -> return restart(current)
                    else -> {
                        mark(current.localId, TransferStore.UPLOAD_FAILED, errorCode)
                        return Result.failure()
                    }
                }
            }
        }

        // Step 3: complete and let the server put the file in place.
        current = update(current, state = TransferStore.UPLOAD_COMPLETING)
        val transferId = current.transferId ?: return Result.failure()
        try {
            client.uploadComplete(transferId)
        } catch (e: BoostException) {
            return when (e.code) {
                ErrorCodes.TRANSFER_INCOMPLETE -> {
                    mark(current.localId, TransferStore.UPLOAD_RETRY_WAIT, e.code)
                    Result.retry()
                }
                ErrorCodes.TRANSFER_EXPIRED, ErrorCodes.TRANSFER_NOT_FOUND -> restart(current)
                ErrorCodes.AUTH_INVALID_TOKEN, ErrorCodes.AUTH_MISSING_TOKEN -> {
                    mark(current.localId, TransferStore.UPLOAD_PAUSED_AUTH, e.code)
                    Result.failure()
                }
                else -> {
                    mark(current.localId, TransferStore.UPLOAD_FAILED, e.code)
                    Result.failure()
                }
            }
        }
        mark(current.localId, TransferStore.UPLOAD_COMPLETED, null)
        return Result.success()
    }

    /** A new attempt needs a new idempotency key, so the offset restarts at zero. */
    private fun restart(current: TransferStore.Upload): Result {
        val updated = update(
            current,
            clientUploadId = UUID.randomUUID().toString(),
            transferId = null,
            confirmedOffset = 0,
            state = TransferStore.UPLOAD_NEW,
        )
        return Result.retry()
    }

    private fun openSource(uri: String): InputStream? {
        return try {
            val parsed = Uri.parse(uri)
            if (parsed.scheme == "file") {
                File(parsed.path ?: return null).inputStream()
            } else {
                applicationContext.contentResolver.openInputStream(parsed)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun sourceSize(uri: String): Long? {
        return try {
            val parsed = Uri.parse(uri)
            if (parsed.scheme == "file") {
                File(parsed.path ?: return null).length()
            } else {
                applicationContext.contentResolver.openFileDescriptor(parsed, "r")?.use { it.statSize }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun skipFully(input: InputStream, count: Long) {
        var skipped = 0L
        val scratch = ByteArray(64 * 1024)
        while (skipped < count) {
            val read = input.read(scratch, 0, minOf((count - skipped), scratch.size.toLong()).toInt())
            if (read <= 0) break
            skipped += read
        }
    }

    private fun decodeChunkResult(body: String): UploadChunkResult? {
        return try {
            val envelope = nanbin.boost.protocol.BoostJson.instance
                .decodeFromString(
                    nanbin.boost.protocol.OkEnvelope.serializer(UploadChunkResult.serializer()),
                    body,
                )
            if (envelope.ok) envelope.result else null
        } catch (e: Exception) {
            null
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

    private fun update(
        row: TransferStore.Upload,
        clientUploadId: String = row.clientUploadId,
        transferId: String? = row.transferId,
        confirmedOffset: Long = row.confirmedOffset,
        chunkSize: Long = row.chunkSize,
        maxChunkBytes: Long = row.maxChunkBytes,
        state: String = row.state,
        lastErrorCode: String? = row.lastErrorCode,
    ): TransferStore.Upload {
        val updated = row.copy(
            clientUploadId = clientUploadId,
            transferId = transferId,
            confirmedOffset = confirmedOffset,
            chunkSize = chunkSize,
            maxChunkBytes = maxChunkBytes,
            state = state,
            lastErrorCode = lastErrorCode,
            updatedAt = System.currentTimeMillis(),
        )
        container.transferStore.saveUpload(updated)
        return updated
    }

    private fun mark(localId: String, state: String, code: String?) {
        val row = container.transferStore.upload(localId) ?: return
        container.transferStore.saveUpload(
            row.copy(state = state, lastErrorCode = code, updatedAt = System.currentTimeMillis()),
        )
    }
}
