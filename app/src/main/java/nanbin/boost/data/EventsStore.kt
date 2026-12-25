package nanbin.boost.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.serialization.json.Json
import nanbin.boost.protocol.DurableEvent

/**
 * PROTOCOL 13.1: the event domain.
 *
 * A dedicated database file keeps the SSE cursor state away from the file
 * transfer state: the cursor is never written into the transfer tables and
 * the byte offsets are never written here.
 */
class EventsStore(context: Context) :
    SQLiteOpenHelper(context, "boost_events.db", null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE event_cursors (" +
                "hub_id TEXT NOT NULL, session_id TEXT NOT NULL, epoch TEXT NOT NULL, " +
                "last_seq INTEGER NOT NULL, cursor TEXT NOT NULL, updated_at INTEGER NOT NULL, " +
                "PRIMARY KEY (hub_id, session_id))"
        )
        db.execSQL(
            "CREATE TABLE transcript_items (" +
                "hub_id TEXT NOT NULL, session_id TEXT NOT NULL, seq INTEGER NOT NULL, " +
                "type TEXT NOT NULL, ts INTEGER NOT NULL, payload TEXT NOT NULL, " +
                "PRIMARY KEY (hub_id, session_id, seq))"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    data class Cursor(
        val epoch: String,
        val lastSeq: Long,
        val cursor: String,
        val updatedAt: Long,
    )

    fun cursor(hubId: String, sessionId: String): Cursor? {
        readableDatabase.rawQuery(
            "SELECT epoch, last_seq, cursor, updated_at FROM event_cursors WHERE hub_id = ? AND session_id = ?",
            arrayOf(hubId, sessionId),
        ).use { row ->
            if (!row.moveToFirst()) return null
            return Cursor(row.getString(0), row.getLong(1), row.getString(2), row.getLong(3))
        }
    }

    /**
     * PROTOCOL 13.4: the cursor is committed in the same transaction as the
     * transcript rows it describes, so a crash can never leave the cursor
     * ahead of the visible messages.
     */
    fun commit(hubId: String, sessionId: String, epoch: String, lastSeq: Long, cursor: String, events: List<DurableEvent>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (event in events) {
                val values = ContentValues().apply {
                    put("hub_id", hubId)
                    put("session_id", sessionId)
                    put("seq", event.seq)
                    put("type", event.type)
                    put("ts", event.ts)
                    put("payload", Json.encodeToString(DurableEvent.serializer(), event))
                }
                db.insertWithOnConflict("transcript_items", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val values = ContentValues().apply {
                put("hub_id", hubId)
                put("session_id", sessionId)
                put("epoch", epoch)
                put("last_seq", lastSeq)
                put("cursor", cursor)
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("event_cursors", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * PROTOCOL 10.9: after a resync the visible window is replaced, older
     * pages that came from the same epoch may stay.
     */
    fun replaceWindow(hubId: String, sessionId: String, epoch: String, headSeq: Long, cursor: String, events: List<DurableEvent>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("transcript_items", "hub_id = ? AND session_id = ?", arrayOf(hubId, sessionId))
            for (event in events) {
                val values = ContentValues().apply {
                    put("hub_id", hubId)
                    put("session_id", sessionId)
                    put("seq", event.seq)
                    put("type", event.type)
                    put("ts", event.ts)
                    put("payload", Json.encodeToString(DurableEvent.serializer(), event))
                }
                db.insertWithOnConflict("transcript_items", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val values = ContentValues().apply {
                put("hub_id", hubId)
                put("session_id", sessionId)
                put("epoch", epoch)
                put("last_seq", headSeq)
                put("cursor", cursor)
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("event_cursors", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun transcript(hubId: String, sessionId: String): List<DurableEvent> {
        val out = ArrayList<DurableEvent>()
        readableDatabase.rawQuery(
            "SELECT payload FROM transcript_items WHERE hub_id = ? AND session_id = ? ORDER BY seq ASC",
            arrayOf(hubId, sessionId),
        ).use { row ->
            while (row.moveToNext()) {
                val event = runCatching {
                    Json.decodeFromString(DurableEvent.serializer(), row.getString(0))
                }.getOrNull()
                if (event != null) out.add(event)
            }
        }
        return out
    }

    fun clearHub(hubId: String) {
        writableDatabase.delete("event_cursors", "hub_id = ?", arrayOf(hubId))
        writableDatabase.delete("transcript_items", "hub_id = ?", arrayOf(hubId))
    }

    companion object {
        private const val VERSION = 1
    }
}
