package nanbin.boost.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * PROTOCOL 13.1: the file transfer domain.
 *
 * Its own database file, so the byte offsets can never leak into the event
 * cursor table and the event cursor can never leak into a transfer row.
 */
class TransferStore(context: Context) :
    SQLiteOpenHelper(context, "boost_transfers.db", null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE downloads (" +
                "local_id TEXT PRIMARY KEY, hub_id TEXT NOT NULL, root_id TEXT NOT NULL, path TEXT NOT NULL, " +
                "name TEXT NOT NULL, dest_uri TEXT, part_path TEXT NOT NULL, transfer_id TEXT, etag TEXT, " +
                "total_bytes INTEGER, sha256 TEXT, expires_at INTEGER, bytes_committed INTEGER NOT NULL, " +
                "state TEXT NOT NULL, attempt INTEGER NOT NULL, last_error_code TEXT, " +
                "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE uploads (" +
                "local_id TEXT PRIMARY KEY, hub_id TEXT NOT NULL, client_upload_id TEXT NOT NULL, " +
                "transfer_id TEXT, source_uri TEXT NOT NULL, root_id TEXT NOT NULL, target_path TEXT NOT NULL, " +
                "size INTEGER NOT NULL, sha256 TEXT, conflict_policy TEXT NOT NULL, " +
                "chunk_size INTEGER NOT NULL, max_chunk_bytes INTEGER NOT NULL, " +
                "confirmed_offset INTEGER NOT NULL, state TEXT NOT NULL, attempt INTEGER NOT NULL, " +
                "last_error_code TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX idx_downloads_state ON downloads(state)")
        db.execSQL("CREATE INDEX idx_uploads_state ON uploads(state)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    data class Download(
        val localId: String,
        val hubId: String,
        val rootId: String,
        val path: String,
        val name: String,
        val destUri: String?,
        val partPath: String,
        val transferId: String?,
        val etag: String?,
        val totalBytes: Long?,
        val sha256: String?,
        val expiresAt: Long?,
        val bytesCommitted: Long,
        val state: String,
        val attempt: Int,
        val lastErrorCode: String?,
        val createdAt: Long,
        val updatedAt: Long,
    )

    data class Upload(
        val localId: String,
        val hubId: String,
        val clientUploadId: String,
        val transferId: String?,
        val sourceUri: String,
        val rootId: String,
        val targetPath: String,
        val size: Long,
        val sha256: String?,
        val conflictPolicy: String,
        val chunkSize: Long,
        val maxChunkBytes: Long,
        val confirmedOffset: Long,
        val state: String,
        val attempt: Int,
        val lastErrorCode: String?,
        val createdAt: Long,
        val updatedAt: Long,
    )

    fun saveDownload(row: Download) {
        writableDatabase.insertWithOnConflict("downloads", null, downloadValues(row), SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun download(localId: String): Download? =
        readDownload("SELECT * FROM downloads WHERE local_id = ?", arrayOf(localId))

    fun downloads(hubId: String? = null): List<Download> {
        val rows = if (hubId == null) {
            readableDatabase.rawQuery("SELECT * FROM downloads ORDER BY created_at DESC", null)
        } else {
            readableDatabase.rawQuery("SELECT * FROM downloads WHERE hub_id = ? ORDER BY created_at DESC", arrayOf(hubId))
        }
        return rows.use { cursor ->
            val out = ArrayList<Download>()
            while (cursor.moveToNext()) out.add(readDownload(cursor))
            out
        }
    }

    fun deleteDownload(localId: String) {
        writableDatabase.delete("downloads", "local_id = ?", arrayOf(localId))
    }

    fun saveUpload(row: Upload) {
        writableDatabase.insertWithOnConflict("uploads", null, uploadValues(row), SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun upload(localId: String): Upload? =
        readUpload("SELECT * FROM uploads WHERE local_id = ?", arrayOf(localId))

    fun uploads(hubId: String? = null): List<Upload> {
        val rows = if (hubId == null) {
            readableDatabase.rawQuery("SELECT * FROM uploads ORDER BY created_at DESC", null)
        } else {
            readableDatabase.rawQuery("SELECT * FROM uploads WHERE hub_id = ? ORDER BY created_at DESC", arrayOf(hubId))
        }
        return rows.use { cursor ->
            val out = ArrayList<Upload>()
            while (cursor.moveToNext()) out.add(readUpload(cursor))
            out
        }
    }

    fun deleteUpload(localId: String) {
        writableDatabase.delete("uploads", "local_id = ?", arrayOf(localId))
    }

    private fun downloadValues(row: Download) = ContentValues().apply {
        put("local_id", row.localId)
        put("hub_id", row.hubId)
        put("root_id", row.rootId)
        put("path", row.path)
        put("name", row.name)
        put("dest_uri", row.destUri)
        put("part_path", row.partPath)
        put("transfer_id", row.transferId)
        put("etag", row.etag)
        put("total_bytes", row.totalBytes)
        put("sha256", row.sha256)
        put("expires_at", row.expiresAt)
        put("bytes_committed", row.bytesCommitted)
        put("state", row.state)
        put("attempt", row.attempt)
        put("last_error_code", row.lastErrorCode)
        put("created_at", row.createdAt)
        put("updated_at", row.updatedAt)
    }

    private fun uploadValues(row: Upload) = ContentValues().apply {
        put("local_id", row.localId)
        put("hub_id", row.hubId)
        put("client_upload_id", row.clientUploadId)
        put("transfer_id", row.transferId)
        put("source_uri", row.sourceUri)
        put("root_id", row.rootId)
        put("target_path", row.targetPath)
        put("size", row.size)
        put("sha256", row.sha256)
        put("conflict_policy", row.conflictPolicy)
        put("chunk_size", row.chunkSize)
        put("max_chunk_bytes", row.maxChunkBytes)
        put("confirmed_offset", row.confirmedOffset)
        put("state", row.state)
        put("attempt", row.attempt)
        put("last_error_code", row.lastErrorCode)
        put("created_at", row.createdAt)
        put("updated_at", row.updatedAt)
    }

    private fun readDownload(sql: String, args: Array<String>): Download? =
        readableDatabase.rawQuery(sql, args).use { cursor ->
            if (!cursor.moveToFirst()) return null
            readDownload(cursor)
        }

    private fun readUpload(sql: String, args: Array<String>): Upload? =
        readableDatabase.rawQuery(sql, args).use { cursor ->
            if (!cursor.moveToFirst()) return null
            readUpload(cursor)
        }

    private fun readDownload(cursor: android.database.Cursor) = Download(
        localId = cursor.getString(cursor.getColumnIndexOrThrow("local_id")),
        hubId = cursor.getString(cursor.getColumnIndexOrThrow("hub_id")),
        rootId = cursor.getString(cursor.getColumnIndexOrThrow("root_id")),
        path = cursor.getString(cursor.getColumnIndexOrThrow("path")),
        name = cursor.getString(cursor.getColumnIndexOrThrow("name")),
        destUri = cursor.getStringOrNull(cursor.getColumnIndexOrThrow("dest_uri")),
        partPath = cursor.getString(cursor.getColumnIndexOrThrow("part_path")),
        transferId = cursor.getStringOrNull(cursor.getColumnIndexOrThrow("transfer_id")),
        etag = cursor.getStringOrNull(cursor.getColumnIndexOrThrow("etag")),
        totalBytes = cursor.getLongOrNull(cursor.getColumnIndexOrThrow("total_bytes")),
        sha256 = cursor.getStringOrNull(cursor.getColumnIndexOrThrow("sha256")),
        expiresAt = cursor.getLongOrNull(cursor.getColumnIndexOrThrow("expires_at")),
        bytesCommitted = cursor.getLong(cursor.getColumnIndexOrThrow("bytes_committed")),
        state = cursor.getString(cursor.getColumnIndexOrThrow("state")),
        attempt = cursor.getInt(cursor.getColumnIndexOrThrow("attempt")),
        lastErrorCode = cursor.getStringOrNull(cursor.getColumnIndexOrThrow("last_error_code")),
        createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
        updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at")),
    )

    private fun readUpload(cursor: android.database.Cursor) = Upload(
        localId = cursor.getString(cursor.getColumnIndexOrThrow("local_id")),
        hubId = cursor.getString(cursor.getColumnIndexOrThrow("hub_id")),
        clientUploadId = cursor.getString(cursor.getColumnIndexOrThrow("client_upload_id")),
        transferId = cursor.getStringOrNull(cursor.getColumnIndexOrThrow("transfer_id")),
        sourceUri = cursor.getString(cursor.getColumnIndexOrThrow("source_uri")),
        rootId = cursor.getString(cursor.getColumnIndexOrThrow("root_id")),
        targetPath = cursor.getString(cursor.getColumnIndexOrThrow("target_path")),
        size = cursor.getLong(cursor.getColumnIndexOrThrow("size")),
        sha256 = cursor.getStringOrNull(cursor.getColumnIndexOrThrow("sha256")),
        conflictPolicy = cursor.getString(cursor.getColumnIndexOrThrow("conflict_policy")),
        chunkSize = cursor.getLong(cursor.getColumnIndexOrThrow("chunk_size")),
        maxChunkBytes = cursor.getLong(cursor.getColumnIndexOrThrow("max_chunk_bytes")),
        confirmedOffset = cursor.getLong(cursor.getColumnIndexOrThrow("confirmed_offset")),
        state = cursor.getString(cursor.getColumnIndexOrThrow("state")),
        attempt = cursor.getInt(cursor.getColumnIndexOrThrow("attempt")),
        lastErrorCode = cursor.getStringOrNull(cursor.getColumnIndexOrThrow("last_error_code")),
        createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
        updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at")),
    )

    companion object {
        private const val VERSION = 1

        // PROTOCOL 13.2: download states.
        const val STATE_QUEUED = "QUEUED"
        const val STATE_ACTIVE = "ACTIVE"
        const val STATE_RETRY_WAIT = "RETRY_WAIT"
        const val STATE_COMPLETING = "COMPLETING"
        const val STATE_COMPLETED = "COMPLETED"
        const val STATE_PAUSED_AUTH = "PAUSED_AUTH"
        const val STATE_FAILED = "FAILED"
        const val STATE_CANCELLED = "CANCELLED"

        // PROTOCOL 13.3: upload states.
        const val UPLOAD_NEW = "NEW"
        const val UPLOAD_ACTIVE = "ACTIVE"
        const val UPLOAD_RETRY_WAIT = "RETRY_WAIT"
        const val UPLOAD_COMPLETING = "COMPLETING"
        const val UPLOAD_COMPLETED = "COMPLETED"
        const val UPLOAD_PAUSED_AUTH = "PAUSED_AUTH"
        const val UPLOAD_FAILED = "FAILED"
        const val UPLOAD_CANCELLED = "CANCELLED"
    }
}

private fun android.database.Cursor.getStringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

private fun android.database.Cursor.getLongOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)
