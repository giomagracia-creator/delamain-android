package com.delamain.ops.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class DelamainDatabase(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE memory_notes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                content TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE chat_messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                active_cores TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE incoming_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source_app TEXT NOT NULL,
                sender TEXT NOT NULL,
                message TEXT NOT NULL,
                notification_key TEXT,
                can_direct_reply INTEGER NOT NULL DEFAULT 0,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE audit_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                action_type TEXT NOT NULL,
                tier TEXT NOT NULL,
                target TEXT NOT NULL,
                status TEXT NOT NULL,
                detail TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Additive migrations go here in future releases.
    }

    // --- Shared Persistent Memory ---

    fun addMemory(category: String, content: String): Long {
        val values = ContentValues().apply {
            put("category", category.ifBlank { "ops" })
            put("content", content.trim())
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("memory_notes", null, values)
    }

    fun updateMemory(id: Long, content: String) {
        val values = ContentValues().apply {
            put("content", content.trim())
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("memory_notes", values, "id = ?", arrayOf(id.toString()))
    }

    fun deleteMemory(id: Long) {
        writableDatabase.delete("memory_notes", "id = ?", arrayOf(id.toString()))
    }

    fun getMemories(limit: Int = 50): List<MemoryNote> {
        val list = mutableListOf<MemoryNote>()
        readableDatabase.query(
            "memory_notes",
            null,
            null,
            null,
            null,
            null,
            "updated_at DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    MemoryNote(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                        category = cursor.getString(cursor.getColumnIndexOrThrow("category")),
                        content = cursor.getString(cursor.getColumnIndexOrThrow("content")),
                        updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"))
                    )
                )
            }
        }
        return list
    }

    // --- Chat History ---

    fun saveChatMessage(message: ChatMessage): Long {
        val values = ContentValues().apply {
            put("role", message.role)
            put("content", message.content)
            // The legacy "active_cores" column now stores the attachment count (no schema migration needed).
            // Line 1: attachment count; remaining lines: the action summary.
            put("active_cores", "attachments=${message.attachmentCount}\n${message.actionSummary}")
            put("timestamp", message.timestamp)
        }
        return writableDatabase.insert("chat_messages", null, values)
    }

    fun getRecentChatMessages(limit: Int = 40): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        readableDatabase.query(
            "chat_messages",
            null,
            null,
            null,
            null,
            null,
            "timestamp DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val legacyRaw = cursor.getString(cursor.getColumnIndexOrThrow("active_cores")).orEmpty()
                val firstLine = legacyRaw.substringBefore('\n')
                val attachments = firstLine.removePrefix("attachments=").toIntOrNull() ?: 0
                val actions = if (legacyRaw.contains('\n')) legacyRaw.substringAfter('\n') else ""
                list.add(
                    ChatMessage(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                        role = cursor.getString(cursor.getColumnIndexOrThrow("role")),
                        content = cursor.getString(cursor.getColumnIndexOrThrow("content")),
                        attachmentCount = attachments,
                        actionSummary = actions,
                        timestamp = cursor.getLong(cursor.getColumnIndexOrThrow("timestamp"))
                    )
                )
            }
        }
        return list.reversed()
    }

    fun clearChatHistory() {
        writableDatabase.delete("chat_messages", null, null)
    }

    // --- Incoming Notifications / SMS / RCS ---

    fun recordIncomingEvent(event: IncomingMessageEvent): Long {
        val values = ContentValues().apply {
            put("source_app", event.sourceApp)
            put("sender", event.sender)
            put("message", event.message)
            put("notification_key", event.notificationKey)
            put("can_direct_reply", if (event.canDirectReply) 1 else 0)
            put("timestamp", event.timestamp)
        }
        return writableDatabase.insert("incoming_events", null, values)
    }

    fun getRecentIncomingEvents(limit: Int = 30): List<IncomingMessageEvent> {
        val list = mutableListOf<IncomingMessageEvent>()
        readableDatabase.query(
            "incoming_events",
            null,
            null,
            null,
            null,
            null,
            "timestamp DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    IncomingMessageEvent(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                        sourceApp = cursor.getString(cursor.getColumnIndexOrThrow("source_app")),
                        sender = cursor.getString(cursor.getColumnIndexOrThrow("sender")),
                        message = cursor.getString(cursor.getColumnIndexOrThrow("message")),
                        notificationKey = cursor.getString(cursor.getColumnIndexOrThrow("notification_key")),
                        canDirectReply = cursor.getInt(cursor.getColumnIndexOrThrow("can_direct_reply")) == 1,
                        timestamp = cursor.getLong(cursor.getColumnIndexOrThrow("timestamp"))
                    )
                )
            }
        }
        return list
    }

    // --- Safety Audit Log ---

    fun recordAudit(
        actionType: String,
        tier: ActionTier,
        target: String,
        status: String,
        detail: String
    ): Long {
        val values = ContentValues().apply {
            put("action_type", actionType)
            put("tier", tier.label)
            put("target", target)
            put("status", status)
            put("detail", detail)
            put("timestamp", System.currentTimeMillis())
        }
        return writableDatabase.insert("audit_log", null, values)
    }

    fun getAuditLog(limit: Int = 50): List<AuditEntry> {
        val list = mutableListOf<AuditEntry>()
        readableDatabase.query(
            "audit_log",
            null,
            null,
            null,
            null,
            null,
            "timestamp DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    AuditEntry(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                        actionType = cursor.getString(cursor.getColumnIndexOrThrow("action_type")),
                        tier = cursor.getString(cursor.getColumnIndexOrThrow("tier")),
                        target = cursor.getString(cursor.getColumnIndexOrThrow("target")),
                        status = cursor.getString(cursor.getColumnIndexOrThrow("status")),
                        detail = cursor.getString(cursor.getColumnIndexOrThrow("detail")),
                        timestamp = cursor.getLong(cursor.getColumnIndexOrThrow("timestamp"))
                    )
                )
            }
        }
        return list
    }

    companion object {
        private const val DB_NAME = "delamain_ops.db"
        private const val DB_VERSION = 1
    }
}
