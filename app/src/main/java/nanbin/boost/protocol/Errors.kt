package nanbin.boost.protocol

import kotlinx.serialization.json.JsonObject

/**
 * Every failure surfaced by the client. The code is the only programmable
 * signal (PROTOCOL 3.4); the message is display-only fallback text.
 */
class BoostException(
    val code: String,
    override val message: String,
    val httpStatus: Int = 0,
    val retryable: Boolean = false,
    val details: JsonObject? = null,
) : Exception(message) {

    /** Token is gone or invalid: stop retrying, drop the stored token (PROTOCOL 9.2). */
    val authInvalid: Boolean
        get() = code == ErrorCodes.AUTH_INVALID_TOKEN ||
            code == ErrorCodes.AUTH_MISSING_TOKEN ||
            code == ErrorCodes.AUTH_WRONG_SCOPE

    /** Pairing ticket is dead: the phone has to scan a new QR code. */
    val pairingDead: Boolean
        get() = code == ErrorCodes.PAIR_INVALID_TICKET ||
            code == ErrorCodes.PAIR_EXPIRED ||
            code == ErrorCodes.PAIR_CANCELLED ||
            code == ErrorCodes.PAIR_REJECTED
}

/** PROTOCOL 14: the subset of the error catalogue the client branches on. */
object ErrorCodes {
    const val REQUEST_MALFORMED = "request/malformed"
    const val REQUEST_VALIDATION_FAILED = "request/validation_failed"
    const val REQUEST_TOO_LARGE = "request/too_large"
    const val REQUEST_UNSUPPORTED_MEDIA_TYPE = "request/unsupported_media_type"
    const val REQUEST_NOT_ACCEPTABLE = "request/not_acceptable"
    const val REQUEST_UNKNOWN_METHOD = "request/unknown_method"
    const val REQUEST_METHOD_NOT_ALLOWED = "request/method_not_allowed"
    const val REQUEST_FORBIDDEN_ORIGIN = "request/forbidden_origin"
    const val REQUEST_IDEMPOTENCY_CONFLICT = "request/idempotency_conflict"
    const val REQUEST_RATE_LIMITED = "request/rate_limited"
    const val REQUEST_REDIRECT_NOT_SUPPORTED = "request/redirect_not_supported"
    const val PROTOCOL_UNSUPPORTED_VERSION = "protocol/unsupported_version"

    const val AUTH_MISSING_TOKEN = "auth/missing_token"
    const val AUTH_INVALID_TOKEN = "auth/invalid_token"
    const val AUTH_WRONG_SCOPE = "auth/wrong_scope"

    const val PAIR_INVALID_TICKET = "pair/invalid_ticket"
    const val PAIR_NOT_FOUND = "pair/not_found"
    const val PAIR_ALREADY_CLAIMED = "pair/already_claimed"
    const val PAIR_ALREADY_COMPLETED = "pair/already_completed"
    const val PAIR_INVALID_STATE = "pair/invalid_state"
    const val PAIR_REJECTED = "pair/rejected"
    const val PAIR_EXPIRED = "pair/expired"
    const val PAIR_CANCELLED = "pair/cancelled"
    const val PAIR_INVALID_CODE = "pair/invalid_code"

    const val SESSION_NOT_FOUND = "session/not_found"
    const val SESSION_BUSY = "session/busy"
    const val SESSION_PRESET_UNKNOWN = "session/preset_unknown"
    const val SESSION_EPOCH_MISMATCH = "session/epoch_mismatch"

    const val APPROVAL_NOT_FOUND = "approval/not_found"
    const val APPROVAL_NOT_OWNED = "approval/not_owned"
    const val APPROVAL_ALREADY_RESOLVED = "approval/already_resolved"

    const val WORKSPACE_ROOT_NOT_FOUND = "workspace/root_not_found"
    const val WORKSPACE_INVALID_PATH = "workspace/invalid_path"
    const val WORKSPACE_PATH_NOT_FOUND = "workspace/path_not_found"
    const val WORKSPACE_PATH_FORBIDDEN = "workspace/path_forbidden"
    const val WORKSPACE_SYMLINK_NOT_ALLOWED = "workspace/symlink_not_allowed"
    const val WORKSPACE_NOT_DIRECTORY = "workspace/not_directory"
    const val WORKSPACE_IS_DIRECTORY = "workspace/is_directory"
    const val WORKSPACE_ALREADY_EXISTS = "workspace/already_exists"
    const val WORKSPACE_NOT_EMPTY = "workspace/not_empty"
    const val WORKSPACE_TOO_LARGE = "workspace/too_large"

    const val TRANSFER_NOT_FOUND = "transfer/not_found"
    const val TRANSFER_EXPIRED = "transfer/expired"
    const val TRANSFER_SOURCE_CHANGED = "transfer/source_changed"
    const val TRANSFER_INVALID_RANGE = "transfer/invalid_range"
    const val TRANSFER_RANGE_NOT_SATISFIABLE = "transfer/range_not_satisfiable"
    const val TRANSFER_OFFSET_MISMATCH = "transfer/offset_mismatch"
    const val TRANSFER_SIZE_MISMATCH = "transfer/size_mismatch"
    const val TRANSFER_CHECKSUM_MISMATCH = "transfer/checksum_mismatch"
    const val TRANSFER_INCOMPLETE = "transfer/incomplete"
    const val TRANSFER_STATE_CONFLICT = "transfer/state_conflict"

    const val SERVER_INTERNAL = "server/internal"
    const val SERVER_BUSY = "server/busy"
    const val SERVER_DRAINING = "server/draining"
    const val SERVER_NOT_READY = "server/not_ready"
    const val SERVER_TOO_MANY_STREAMS = "server/too_many_streams"

    // Client-local codes, PROTOCOL 14.5.
    const val DOWNLOAD_INTEGRITY_FAILED = "download/integrity_failed"
    const val DOWNLOAD_PROTOCOL_ERROR = "download/protocol_error"
    const val UPLOAD_SOURCE_CHANGED = "upload/source_changed"
    const val CLIENT_CANCELLED = "client/cancelled"
    const val CLIENT_PROTOCOL_ERROR = "client/protocol_error"
}
