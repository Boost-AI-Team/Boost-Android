package nanbin.boost.net

/**
 * PROTOCOL 12.3 and 13.2: how a transfer response is merged into the local
 * part file.
 *
 * The rules live in a pure function so they can be tested without a server
 * and without a device.
 */
object TransferPolicy {

    enum class Download {
        /** 206: append the body to the part file. */
        APPEND,

        /** 200: the whole file was sent, rewrite the part file from zero. */
        OVERWRITE,

        /** 416 and the local length already matches: the file is complete. */
        COMPLETE,

        /** The local content does not match: drop it and start over. */
        RESET,

        /** The token is gone: pause until the phone is paired again. */
        AUTH,

        /** Transient problem: keep the part file and retry. */
        RETRY,

        /** Permanent problem: stop with an error. */
        FAIL,
    }

    data class DownloadDecision(
        val action: Download,
        val errorCode: String? = null,
    )

    /**
     * @param status HTTP status of the content response
     * @param contentRange the Content-Range header, may be null
     * @param contentLength the Content-Length header, may be null
     * @param total the size the ticket announced
     * @param localSize the current length of the part file
     */
    fun decideDownload(
        status: Int,
        contentRange: String?,
        contentLength: Long?,
        total: Long,
        localSize: Long,
        errorCode: String? = null,
    ): DownloadDecision {
        return when {
            status == 206 -> {
                val start = rangeStart(contentRange)
                val rangeTotal = rangeTotal(contentRange)
                val length = contentLength
                if (start == null || rangeTotal == null || start != localSize || rangeTotal != total) {
                    DownloadDecision(Download.RESET, "download/protocol_error")
                } else if (length != null && length != total - localSize) {
                    DownloadDecision(Download.RESET, "download/protocol_error")
                } else {
                    DownloadDecision(Download.APPEND)
                }
            }
            status == 200 -> {
                if (contentLength == null || contentLength != total) {
                    DownloadDecision(Download.RESET, "download/protocol_error")
                } else {
                    DownloadDecision(Download.OVERWRITE)
                }
            }
            status == 416 -> {
                val declared = rangeTotal(contentRange)
                if (declared != null && declared == total && localSize == total) {
                    DownloadDecision(Download.COMPLETE)
                } else {
                    DownloadDecision(Download.RESET, "download/protocol_error")
                }
            }
            status == 401 -> DownloadDecision(Download.AUTH, "auth/invalid_token")
            status == 403 -> DownloadDecision(Download.FAIL, errorCode ?: "workspace/path_forbidden")
            status == 404 -> DownloadDecision(Download.RESET, errorCode)
            status == 410 -> DownloadDecision(Download.RESET, errorCode ?: "transfer/expired")
            status == 412 -> DownloadDecision(Download.RESET, errorCode ?: "transfer/source_changed")
            status == 408 || status == 429 || status >= 500 -> DownloadDecision(Download.RETRY, errorCode)
            status in 300..399 -> DownloadDecision(Download.FAIL, "request/redirect_not_supported")
            else -> DownloadDecision(Download.FAIL, errorCode ?: "client/protocol_error")
        }
    }

    enum class Upload {
        /** The chunk was accepted and the offset moved forward. */
        ACCEPT,

        /** The server offset differs: read the authoritative offset and continue. */
        CALIBRATE,

        /** Same chunk again with a new hash: retry once. */
        RETRY_CHUNK,

        /** The session is gone: a new attempt starts from zero. */
        RESTART,

        /** The token is gone: pause until the phone is paired again. */
        AUTH,

        /** Transient problem: keep the confirmed offset and retry. */
        RETRY,

        /** Permanent problem: stop with an error. */
        FAIL,
    }

    data class UploadDecision(
        val action: Upload,
        val errorCode: String? = null,
    )

    fun decideUpload(status: Int, errorCode: String? = null): UploadDecision {
        return when {
            status in 200..299 -> UploadDecision(Upload.ACCEPT)
            status == 401 -> UploadDecision(Upload.AUTH, "auth/invalid_token")
            status == 409 && errorCode == "transfer/offset_mismatch" -> UploadDecision(Upload.CALIBRATE, errorCode)
            status == 409 && errorCode == "transfer/checksum_mismatch" -> UploadDecision(Upload.RETRY_CHUNK, errorCode)
            status == 410 || status == 404 -> UploadDecision(Upload.RESTART, errorCode)
            status == 409 && errorCode == "transfer/incomplete" -> UploadDecision(Upload.RETRY, errorCode)
            status == 408 || status == 429 || status >= 500 -> UploadDecision(Upload.RETRY, errorCode)
            else -> UploadDecision(Upload.FAIL, errorCode ?: "client/protocol_error")
        }
    }

    fun rangeStart(contentRange: String?): Long? {
        val value = contentRange ?: return null
        val cleaned = value.substringAfter("bytes", "").trim().removePrefix("=")
        return cleaned.substringBefore('-').trim().toLongOrNull()
    }

    fun rangeTotal(contentRange: String?): Long? {
        val value = contentRange ?: return null
        val cleaned = value.substringAfter("bytes", "").trim().removePrefix("=")
        if (!cleaned.contains('/')) return null
        return cleaned.substringAfter('/').trim().toLongOrNull()
    }
}
