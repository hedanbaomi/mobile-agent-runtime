// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import runtime.mobileagent.domain.AppError
import runtime.mobileagent.domain.Conversation
import runtime.mobileagent.domain.EntityId
import runtime.mobileagent.domain.ErrorCode
import runtime.mobileagent.domain.AppException
import runtime.mobileagent.domain.ImagePart
import runtime.mobileagent.domain.Message
import runtime.mobileagent.domain.MessagePart
import runtime.mobileagent.domain.RetryClass
import runtime.mobileagent.domain.TextPart
import runtime.mobileagent.domain.ToolCallPart
import runtime.mobileagent.domain.ToolResultPart
import runtime.mobileagent.domain.CitationPart
import runtime.mobileagent.domain.DiffPart
import runtime.mobileagent.domain.ErrorPart
import runtime.mobileagent.domain.MessagePartLimits
import runtime.mobileagent.domain.ReasoningPart
import runtime.mobileagent.domain.RefusalPart
import runtime.mobileagent.domain.Utc

/** Conversation and typed message persistence. Message content is append-only; status is mutable. */
class ConversationRepository(
    private val db: SqlConnection,
    private val clock: () -> String = { Utc.nowIso() },
) {
    private val json = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        encodeDefaults = true
        classDiscriminator = "type"
    }

    fun create(
        snapshotId: String,
        title: String,
        conversationId: String = EntityId.random().value,
        at: String = clock(),
    ): Conversation = db.transaction {
        requireId(snapshotId, "snapshotId")
        requireText(title, "title")
        requireId(conversationId, "conversationId")
        if (db.query("SELECT id FROM agent_snapshots WHERE id=?", listOf(snapshotId)).isEmpty()) {
            throw invalid("Agent snapshot $snapshotId does not exist")
        }
        if (db.query("SELECT id FROM conversations WHERE id=?", listOf(conversationId)).isNotEmpty()) {
            throw invalid("Conversation $conversationId already exists")
        }
        val conversation = Conversation(conversationId, snapshotId, title.trim(), at, at)
        db.execute(
            "INSERT INTO conversations(id,snapshot_id,agent_snapshot_id,title,created_at,updated_at) VALUES(?,?,?,?,?,?)",
            listOf(conversation.id, conversation.snapshotId, conversation.snapshotId, conversation.title, conversation.createdAt, conversation.updatedAt),
        )
        WorldBookRepository(db, clock).initializeConversation(conversation.id)
        conversation
    }

    fun createConversation(
        snapshotId: String,
        title: String,
        conversationId: String = EntityId.random().value,
        at: String = clock(),
    ): Conversation = create(snapshotId, title, conversationId, at)

    /** Compatibility overload for callers that already assembled the durable Conversation value. */
    fun create(conversation: Conversation): Conversation = db.transaction {
        create(conversation.snapshotId, conversation.title, conversation.id, conversation.createdAt)
        db.execute("UPDATE conversations SET archived=?,updated_at=? WHERE id=?", listOf(if (conversation.archived) 1 else 0, conversation.updatedAt, conversation.id))
        checkNotNull(get(conversation.id))
    }

    fun createConversation(conversation: Conversation): Conversation = create(conversation)

    fun get(id: String): Conversation? =
        db.query("SELECT * FROM conversations WHERE id=?", listOf(id)).singleOrNull()?.toConversation()

    fun conversation(id: String): Conversation? = get(id)

    fun list(): List<Conversation> =
        db.query("SELECT * FROM conversations ORDER BY updated_at DESC,id").map { it.toConversation() }

    fun listActive(): List<Conversation> = listByArchive(false)

    fun listArchived(): List<Conversation> = listByArchive(true)

    /** Keyset UI projection. Full durable history remains available to execution and export. */
    fun page(archived: Boolean = false, after: ConversationCursor? = null, limit: Int = 50): ConversationPage =
        queryPage(archived, after, limit, null)

    /** Literal substring search on active titles. Do not touch message bodies or archived chats. */
    suspend fun searchActiveTitles(query: String, after: ConversationCursor? = null, limit: Int = 50): ConversationPage {
        require(query.isNotBlank() && '\u0000' !in query && limit in 1..100)
        val needle = query.trim()
        // SQLite lower() handles ASCII only. For other cased scripts use the same Unicode
        // comparison as the drawer, visiting bounded pages and checking cancellation between reads.
        if (needle.none { it.isSurrogate() || (it.code > 127 && it.lowercaseChar() != it.uppercaseChar()) }) {
            return queryPage(false, after, limit, needle)
        }
        var cursor = after
        val hits = mutableListOf<Conversation>()
        do {
            currentCoroutineContext().ensureActive()
            val batch = page(archived = false, after = cursor, limit = 100)
            for (row in batch.conversations) {
                if (!row.title.contains(needle, ignoreCase = true)) continue
                if (hits.size == limit) {
                    val last = hits.last()
                    return ConversationPage(hits, ConversationCursor(last.updatedAt, last.id))
                }
                hits += row
            }
            cursor = batch.nextCursor
        } while (cursor != null)
        return ConversationPage(hits, null)
    }

    private fun queryPage(archived: Boolean, after: ConversationCursor?, limit: Int, title: String?): ConversationPage {
        require(limit in 1..100)
        val args = mutableListOf<Any?>(if (archived) 1 else 0)
        val cursor = if (after == null) "" else {
            requireId(after.id, "conversation cursor")
            args.addAll(listOf(after.updatedAt, after.updatedAt, after.id))
            " AND (updated_at < ? OR (updated_at = ? AND id > ?))"
        }
        // SQLite lower() folds ASCII, while CJK text, '%' and '_' are matched literally.
        val filter = if (title == null) "" else {
            args += title
            // The drawer also folds dotted/dotless I, long S and the Kelvin sign into
            // ASCII. Apply only the necessary constant expressions. User text stays bound.
            var folded = "lower(title)"
            if (title.contains('i', ignoreCase = true)) folded = "replace(replace($folded,'İ','i'),'ı','i')"
            if (title.contains('s', ignoreCase = true)) folded = "replace($folded,'ſ','s')"
            if (title.contains('k', ignoreCase = true)) folded = "replace($folded,'K','k')"
            " AND instr($folded,lower(?))>0"
        }
        args += limit + 1
        val rows = db.query("SELECT * FROM conversations WHERE archived=?$cursor$filter ORDER BY updated_at DESC,id LIMIT ?", args)
            .map { it.toConversation() }
        val visible = rows.take(limit)
        return ConversationPage(visible, visible.lastOrNull()?.takeIf { rows.size > limit }?.let { ConversationCursor(it.updatedAt, it.id) })
    }

    private fun listByArchive(archived: Boolean): List<Conversation> =
        db.query("SELECT * FROM conversations WHERE archived=? ORDER BY updated_at DESC,id", listOf(if (archived) 1 else 0))
            .map { it.toConversation() }

    /** Edit only the visible title. An old dialog must not overwrite a later edit or revive an archive. */
    fun rename(id: String, expectedTitle: String, title: String): Boolean = db.transaction {
        requireId(id, "conversationId")
        val next = title.trim()
        requireText(next, "title")
        require(next.length <= 96 && next.none { it.isISOControl() }) { "Invalid conversation title" }
        val current = get(id) ?: return@transaction false
        if (current.archived || current.title != expectedTitle) return@transaction false
        db.execute("UPDATE conversations SET title=? WHERE id=? AND title=? AND archived=0",
            listOf(next, id, expectedTitle))
        get(id)?.title == next
    }

    /** Archive changes visibility only, never transcript, snapshot or message timestamps. */
    fun setArchived(id: String, archived: Boolean): Boolean = db.transaction {
        if (get(id) == null) return@transaction false
        if (db.query("SELECT run_id FROM runs WHERE conversation_id=? AND state NOT IN ('COMPLETED','CANCELLED','FAILED','BUDGET_EXHAUSTED','UNKNOWN_OUTCOME') LIMIT 1", listOf(id)).isNotEmpty()) {
            return@transaction false
        }
        db.execute("UPDATE conversations SET archived=? WHERE id=?", listOf(if (archived) 1 else 0, id))
        true
    }

    fun delete(id: String): Boolean {
        if (get(id) == null) return false
        if (db.query("SELECT run_id FROM runs WHERE conversation_id=? LIMIT 1", listOf(id)).isNotEmpty()) return false
        db.transaction {
            db.execute("DELETE FROM message_parts WHERE message_id IN (SELECT id FROM messages WHERE conversation_id=?)", listOf(id))
            db.execute("DELETE FROM messages WHERE conversation_id=?", listOf(id))
            db.execute("DELETE FROM world_book_effects WHERE conversation_id=?", listOf(id))
            db.execute("DELETE FROM world_book_conversations WHERE conversation_id=?", listOf(id))
            db.execute("DELETE FROM trpg_run_receipts WHERE conversation_id=?", listOf(id))
            db.execute("DELETE FROM trpg_sessions WHERE conversation_id=?", listOf(id))
            db.execute("DELETE FROM conversations WHERE id=?", listOf(id))
        }
        return true
    }

    fun appendMessage(message: Message): Message = db.transaction {
        validateMessage(message)
        val durable = if (message.parts.isEmpty() && message.text.isNotEmpty()) {
            message.copy(parts = listOf(TextPart(message.text)))
        } else {
            message
        }
        if (db.query("SELECT id FROM conversations WHERE id=?", listOf(durable.conversationId)).singleOrNull() == null) {
            throw invalid("Conversation ${durable.conversationId} does not exist")
        }
        if (durable.parentMessageId != null) {
            val parent = db.query("SELECT conversation_id FROM messages WHERE id=?", listOf(durable.parentMessageId)).singleOrNull()
                ?: throw invalid("Parent message ${durable.parentMessageId} does not exist")
            if (parent.string("conversation_id") != durable.conversationId) throw invalid("Message parent belongs to another conversation")
        }
        val existing = db.query("SELECT * FROM messages WHERE id=?", listOf(durable.id)).singleOrNull()
        if (existing != null) {
            val stored = existing.toMessage(json)
            if (stored != durable) throw invalid("Message ${durable.id} is immutable")
            return@transaction stored
        }
        if (durable.role == runtime.mobileagent.domain.MessageRole.USER &&
            db.query("SELECT archived FROM conversations WHERE id=?", listOf(durable.conversationId)).single().long("archived") == 1L
        ) {
            throw invalid("已归档的对话为只读，请先恢复后继续。")
        }
        val parts = durable.parts
        db.execute(
            "INSERT INTO messages(id,conversation_id,parent_message_id,role,text,status,created_at,parts_json,metadata_json,chronology_key) VALUES(?,?,?,?,?,?,?,?,?,?)",
            listOf(
                durable.id,
                durable.conversationId,
                durable.parentMessageId,
                durable.role.name,
                durable.text,
                durable.status,
                durable.createdAt,
                json.encodeToString(parts),
                durable.metadataJson,
                MessageChronology.key(durable.createdAt),
            ),
        )
        db.execute("UPDATE messages SET chronology_ordinal=rowid WHERE id=?", listOf(durable.id))
        parts.forEachIndexed { index, part ->
            db.execute(
                "INSERT INTO message_parts(id,message_id,ordinal,part_type,payload_json) VALUES(?,?,?,?,?)",
                listOf(
                    "${durable.id}:$index",
                    durable.id,
                    index,
                    partType(part),
                    json.encodeToString(part),
                ),
            )
        }
        db.execute("UPDATE conversations SET updated_at=? WHERE id=?", listOf(durable.createdAt, durable.conversationId))
        durable
    }

    /**
     * Persist a partial assistant response without creating a second message row.  Only an
     * existing ASSISTANT message whose current status is STREAMING can be changed; once a caller
     * stores a terminal status (including UNKNOWN_OUTCOME), later checkpoints are ignored and the
     * terminal row is returned unchanged.
     */
    fun checkpointAssistant(
        messageId: String,
        text: String,
        parts: List<MessagePart>,
        metadataJson: String = "{}",
        status: String = "STREAMING",
    ): Message = db.transaction {
        val existing = db.query("SELECT * FROM messages WHERE id=?", listOf(messageId)).singleOrNull()
            ?: throw invalid("Message $messageId does not exist")
        val stored = existing.toMessage(json)
        if (stored.role != runtime.mobileagent.domain.MessageRole.ASSISTANT) {
            throw invalid("Only assistant messages may be checkpointed")
        }
        if (stored.status != STREAMING_STATUS) return@transaction stored
        val updated = stored.copy(text = text, parts = parts, metadataJson = metadataJson, status = status)
        validateMessage(updated)
        db.execute(
            "UPDATE messages SET text=?,status=?,parts_json=?,metadata_json=? WHERE id=?",
            listOf(updated.text, updated.status, json.encodeToString(updated.parts), updated.metadataJson, updated.id),
        )
        val existingParts = db.query(
            "SELECT ordinal, part_type, payload_json FROM message_parts WHERE message_id=? ORDER BY ordinal ASC",
            listOf(updated.id),
        )
        val existingByOrdinal = existingParts.associateBy { it.long("ordinal").toInt() }
        updated.parts.forEachIndexed { index, part ->
            val type = partType(part)
            val payload = json.encodeToString(part)
            val existingRow = existingByOrdinal[index]
            if (existingRow != null) {
                if (existingRow.string("part_type") != type || existingRow.string("payload_json") != payload) {
                    db.execute(
                        "UPDATE message_parts SET part_type=?, payload_json=? WHERE message_id=? AND ordinal=?",
                        listOf(type, payload, updated.id, index),
                    )
                }
            } else {
                db.execute(
                    "INSERT INTO message_parts(id,message_id,ordinal,part_type,payload_json) VALUES(?,?,?,?,?)",
                    listOf("${updated.id}:$index", updated.id, index, type, payload),
                )
            }
        }
        if (existingParts.any { it.long("ordinal") >= updated.parts.size }) {
            db.execute(
                "DELETE FROM message_parts WHERE message_id=? AND ordinal >= ?",
                listOf(updated.id, updated.parts.size),
            )
        }
        db.execute("UPDATE conversations SET updated_at=? WHERE id=?", listOf(clock(), updated.conversationId))
        updated
    }

    fun checkpoint(
        messageId: String,
        text: String,
        parts: List<MessagePart>,
        metadataJson: String = "{}",
        status: String = STREAMING_STATUS,
    ): Message = checkpointAssistant(messageId, text, parts, metadataJson, status)

    fun append(
        conversationId: String,
        role: runtime.mobileagent.domain.MessageRole,
        text: String = "",
        status: String = "COMPLETE",
        parentMessageId: String? = null,
        parts: List<MessagePart> = if (text.isBlank()) emptyList() else listOf(TextPart(text)),
        messageId: String = EntityId.random().value,
        createdAt: String = clock(),
        metadataJson: String = "{}",
    ): Message = appendMessage(
        Message(messageId, conversationId, parentMessageId, role, text, status, createdAt, parts, metadataJson),
    )

    fun message(id: String): Message? =
        db.query("SELECT * FROM messages WHERE id=?", listOf(id)).singleOrNull()?.toMessage(json)

    fun messages(conversationId: String): List<Message> {
        MessageChronology.backfill(db, conversationId)
        // Equivalent instants tie by durable insertion order, never opaque UUID or spelling.
        // Append/import publish both derived fields atomically; decode on the normal reader.
        return db.query("SELECT * FROM messages WHERE conversation_id=? ORDER BY chronology_key,chronology_ordinal", listOf(conversationId))
            .map { it.toMessage(json) }
    }

    fun listMessages(conversationId: String): List<Message> = messages(conversationId)

    /** Older pages use the same indexed instant/rowid order as the full transcript. */
    fun messagePage(conversationId: String, beforeMessageId: String? = null, limit: Int = 50): MessagePage = db.transaction {
        requireId(conversationId, "conversationId")
        require(limit in 1..100)
        MessageChronology.backfill(db, conversationId)
        val args = mutableListOf<Any?>(conversationId)
        val before = if (beforeMessageId == null) "" else {
            requireId(beforeMessageId, "message cursor")
            val anchor = db.query("SELECT chronology_key,chronology_ordinal AS sequence FROM messages WHERE id=? AND conversation_id=?",
                listOf(beforeMessageId, conversationId)).singleOrNull() ?: throw invalid("Message cursor is no longer available")
            args.addAll(listOf(anchor.string("chronology_key"), anchor.long("sequence")))
            " AND (chronology_key,chronology_ordinal) < (?,?)"
        }
        args += limit + 1
        val rows = db.query("SELECT * FROM messages WHERE conversation_id=?$before ORDER BY chronology_key DESC,chronology_ordinal DESC LIMIT ?", args)
            .map { it.toMessage(json) }
        val visible = rows.take(limit).asReversed()
        MessagePage(visible, visible.firstOrNull()?.id?.takeIf { rows.size > limit })
    }

    fun updateMessageStatus(messageId: String, status: String): Boolean {
        requireText(status, "status")
        val changed = db.query("SELECT id FROM messages WHERE id=?", listOf(messageId)).isNotEmpty()
        if (!changed) return false
        db.execute("UPDATE messages SET status=? WHERE id=?", listOf(status, messageId))
        return true
    }

    private fun validateMessage(message: Message) {
        requireId(message.id, "message.id")
        requireId(message.conversationId, "message.conversationId")
        message.parentMessageId?.let { requireId(it, "message.parentMessageId") }
        requireText(message.status, "message.status")
        requireText(message.createdAt, "message.createdAt")
        if (message.text.length > MAX_TEXT) throw invalid("Message text is too long")
        parseObject(message.metadataJson, "message.metadataJson")
        if (message.parts.size > MessagePartLimits.MAX_PART_COUNT) {
            throw invalid("Message contains too many parts")
        }
        var encodedPartBytes = 0L
        message.parts.forEach { part ->
            val encoded = runCatching { json.encodeToString<MessagePart>(part) }
                .getOrElse { throw invalid("Message part cannot be serialized") }
            encodedPartBytes += encoded.toByteArray(Charsets.UTF_8).size
            if (encodedPartBytes > MessagePartLimits.MAX_TOTAL_ENCODED_BYTES) {
                throw invalid("Message parts exceed the durable size limit")
            }
            when (part) {
                is TextPart -> if (part.value.length > MAX_TEXT) throw invalid("Text message part is too long")
                is ReasoningPart -> Unit // Constructor enforces bounded, non-empty provider content.
                is RefusalPart -> Unit // Constructor enforces bounded, non-empty provider content.
                is ImagePart -> requireId(part.assetId, "image.assetId")
                is ToolCallPart -> {
                    requireId(part.callId, "tool.callId")
                    requireText(part.name, "tool.name")
                    parseObject(part.argumentsJson, "tool.argumentsJson")
                }
                is ToolResultPart -> {
                    requireId(part.callId, "toolResult.callId")
                    requireText(part.status, "toolResult.status")
                    if (part.resultJson.length > MAX_TEXT) throw invalid("Tool result is too long")
                    parseObject(part.resultJson, "toolResult.resultJson")
                }
                is DiffPart -> Unit // Constructor enforces bounded, path-safe display data.
                is ErrorPart -> Unit // Constructor and enum enforce a safe typed error surface.
                is CitationPart -> requireId(part.citationId, "citation.citationId")
            }
        }
    }

    private fun parseObject(raw: String, field: String) {
        val element = runCatching { json.parseToJsonElement(raw) }.getOrElse { throw invalid("$field must be a JSON object") }
        if (element !is kotlinx.serialization.json.JsonObject) throw invalid("$field must be a JSON object")
    }

    private fun partType(part: MessagePart): String = when (part) {
        is TextPart -> "text"
        is ReasoningPart -> "reasoning"
        is RefusalPart -> "refusal"
        is ImagePart -> "image"
        is ToolCallPart -> "tool_call"
        is ToolResultPart -> "tool_result"
        is DiffPart -> "diff"
        is ErrorPart -> "error"
        is CitationPart -> "citation"
    }

    private fun SqlRow.toConversation(): Conversation = Conversation(
        id = string("id"),
        snapshotId = string("snapshot_id"),
        title = string("title"),
        createdAt = string("created_at"),
        updatedAt = string("updated_at"),
        archived = long("archived") == 1L,
    )

    private fun SqlRow.toMessage(json: Json): Message {
        val rawParts = string("parts_json").ifBlank { "[]" }
        val decoded = runCatching { json.decodeFromString<List<MessagePart>>(rawParts) }.getOrElse {
            throw invalid("Persisted message parts are invalid")
        }
        val parts = if (decoded.isEmpty() && string("text").isNotBlank()) listOf(TextPart(string("text"))) else decoded
        val message = Message(
            id = string("id"),
            conversationId = string("conversation_id"),
            parentMessageId = string("parent_message_id").ifBlank { null },
            role = runCatching { runtime.mobileagent.domain.MessageRole.valueOf(string("role")) }
                .getOrElse { throw invalid("Persisted message role is invalid") },
            text = string("text"),
            status = string("status"),
            createdAt = string("created_at"),
            parts = parts,
            metadataJson = string("metadata_json").ifBlank { "{}" },
        )
        // Re-validate rows on read as well as on write.  This keeps hand-edited or partially
        // migrated parts fail-closed instead of allowing malformed JSON into the runtime.
        validateMessage(message)
        return message
    }

    private fun requireId(value: String, field: String) {
        requireText(value, field)
        if (!SAFE_ID.matches(value)) throw invalid("$field contains unsafe characters")
    }

    private fun requireText(value: String, field: String) {
        if (value.isBlank() || value.length > MAX_TEXT) throw invalid("$field is empty or too long")
    }

    private fun invalid(message: String): AppException = AppError(
        code = ErrorCode.INVALID_CONFIG,
        userMessage = message,
        retryClass = RetryClass.USER_ACTION,
        stage = "conversation-persistence",
        operationId = "conversation-write",
        sanitizedDetails = message,
    ).asException()

    companion object {
        private const val MAX_TEXT = 1_000_000
        private val SAFE_ID = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,255}")
        private const val STREAMING_STATUS = "STREAMING"
    }
}
