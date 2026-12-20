// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

/** The immutable host identity of a source; all four parts must be present to merge bindings. */
private data class SourceIdentity(
    val knowledgeBaseId: String,
    val source: String,
    val documentVersionId: String,
    val chunkId: String,
    val assetId: String?,
)

/**
 * The host's bindings for one reply.
 *
 * `citationIds` is the admission list: an id outside it is never recognized.  Two bindings of
 * the same immutable identity share one canonical id; a binding without a complete identity
 * keeps its own id, so it is deduplicated by exact id only.
 */
internal class BoundSources(citationIds: List<String>, citations: List<ChatCitationUi>) {
    private val canonicalByBoundId = LinkedHashMap<String, String>()
    private val canonicalByChunkId = HashMap<String, LinkedHashSet<String>>()
    private val incompleteChunks = HashSet<String>()

    init {
        val byId = HashMap<String, ChatCitationUi>()
        citations.forEach { if (!byId.containsKey(it.id)) byId[it.id] = it }
        val canonicalByIdentity = LinkedHashMap<SourceIdentity, String>()
        citationIds.forEach { id ->
            if (id.isBlank() || canonicalByBoundId.containsKey(id)) return@forEach
            val source = byId[id] ?: return@forEach
            val identity = source.identity()
            val canonical = if (identity == null) id else canonicalByIdentity.getOrPut(identity) { id }
            canonicalByBoundId[id] = canonical
        }
        canonicalByBoundId.forEach { (id, canonical) ->
            val source = byId[id] ?: return@forEach
            val chunkId = source.chunkId.takeIf { it.isNotBlank() } ?: return@forEach
            if (source.identity() == null) incompleteChunks.add(chunkId)
            canonicalByChunkId.getOrPut(chunkId) { LinkedHashSet() }.add(canonical)
        }
    }

    /** The canonical id for a token id, or null when the token is not an admitted source. */
    fun resolve(tokenId: String): String? {
        canonicalByBoundId[tokenId]?.let { return it }
        if (tokenId in incompleteChunks) return null
        return canonicalByChunkId[tokenId]?.singleOrNull()
    }
}

private fun ChatCitationUi.identity(): SourceIdentity? {
    if (knowledgeBaseId.isBlank() || source.isBlank()) return null
    if (documentVersionId.isBlank() || chunkId.isBlank()) return null
    return SourceIdentity(knowledgeBaseId, source, documentVersionId, chunkId, assetId)
}
