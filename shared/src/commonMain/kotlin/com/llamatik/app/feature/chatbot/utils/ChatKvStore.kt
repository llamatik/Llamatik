package com.llamatik.app.feature.chatbot.utils

import co.touchlab.kermit.Logger
import com.llamatik.app.platform.AppStorage
import com.llamatik.core.platform.LlamaBridge

/**
 * Keeps one saved KV cache per chat, so reopening a chat continues from where it stopped instead of
 * re-reading the whole history.
 *
 * Each chat has a state file and a small `.meta` file holding a fingerprint of what produced the state
 * (model, context length, flash attention). A state only loads into the same configuration, so
 * [restore] deletes it and returns `false` when the fingerprint no longer matches.
 *
 * A restored state is never trusted over the conversation: the next turn goes through
 * [LlamaBridge.generateContinueStream], which reuses only the prefix shared with the new prompt. If
 * earlier messages were edited or removed, decoding restarts from the first difference.
 *
 * The files hold the conversation in model form, so they are removed with the chat ([delete]), and
 * can be wiped from the settings ([clearAll]).
 */
object ChatKvStore {
    private const val DIR = "kv_cache"
    private const val INDEX = "$DIR/index.txt"

    fun fingerprint(modelName: String?, contextLength: Int, flashAttention: Boolean): String =
        "v1|${modelName.orEmpty()}|ctx=$contextLength|fa=$flashAttention"

    /** Saves the live KV cache as [chatId]'s state. Call only when it holds exactly that chat. */
    suspend fun save(chatId: String, fingerprint: String): Boolean {
        // Drop the old meta first so a crash halfway through the write cannot leave a valid-looking pair.
        AppStorage.delete(metaPath(chatId))
        val ok = runCatching { LlamaBridge.sessionSave(AppStorage.absolutePath(statePath(chatId))) }
            .getOrDefault(false)
        if (ok) {
            AppStorage.writeBytes(metaPath(chatId), fingerprint.encodeToByteArray())
            addToIndex(chatId)
        } else {
            AppStorage.delete(statePath(chatId))
        }
        Logger.d { "ChatKvStore: save chat=$chatId ok=$ok" }
        return ok
    }

    /** Loads [chatId]'s saved state into the live KV cache. Returns `true` only if it was restored. */
    suspend fun restore(chatId: String, fingerprint: String): Boolean {
        if (!AppStorage.exists(metaPath(chatId))) return false
        val stored = AppStorage.readBytes(metaPath(chatId))?.decodeToString()
        if (stored != fingerprint) {
            delete(chatId)
            return false
        }
        val ok = runCatching { LlamaBridge.sessionLoad(AppStorage.absolutePath(statePath(chatId))) }
            .getOrDefault(false)
        if (!ok) delete(chatId)
        Logger.d { "ChatKvStore: restore chat=$chatId ok=$ok" }
        return ok
    }

    suspend fun delete(chatId: String) {
        AppStorage.delete(metaPath(chatId))
        AppStorage.delete(statePath(chatId))
        writeIndex(readIndex() - safe(chatId))
    }

    /** Deletes every saved state. Chats are untouched: they just re-read their history when reopened. */
    suspend fun clearAll() {
        readIndex().forEach { id ->
            AppStorage.delete("$DIR/$id.meta")
            AppStorage.delete("$DIR/$id.state")
        }
        writeIndex(emptySet())
    }

    /** Deletes the states of chats that no longer exist (deleted, or dropped by the history limit). */
    suspend fun prune(existingChatIds: Collection<String>) {
        val keep = existingChatIds.map(::safe).toSet()
        val stale = readIndex() - keep
        if (stale.isEmpty()) return
        stale.forEach { id ->
            AppStorage.delete("$DIR/$id.meta")
            AppStorage.delete("$DIR/$id.state")
        }
        writeIndex(readIndex() - stale)
    }

    // The states are not listable on every platform, so the saved chat ids are kept in a small index.
    private suspend fun readIndex(): Set<String> =
        AppStorage.readBytes(INDEX)?.decodeToString()?.lines()?.filter { it.isNotBlank() }?.toSet().orEmpty()

    private suspend fun writeIndex(ids: Set<String>) {
        if (ids.isEmpty()) AppStorage.delete(INDEX) else AppStorage.writeBytes(INDEX, ids.joinToString("\n").encodeToByteArray())
    }

    private suspend fun addToIndex(chatId: String) = writeIndex(readIndex() + safe(chatId))

    private fun safe(chatId: String) = chatId.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun statePath(chatId: String) = "$DIR/${safe(chatId)}.state"
    private fun metaPath(chatId: String) = "$DIR/${safe(chatId)}.meta"
}
