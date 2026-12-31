// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.knowledge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes

class MediaKindMarkdownTest {
    @Test
    fun markdownImageReferenceIsDetected() {
        val text = "See ![oven](photo.png) for the layout."
        assertTrue(MediaKind.markdownReferencesImages(text))
        assertEquals(SourceFormat.MARKDOWN, MediaKind.detect("recipe.md", "text/markdown", text.toByteArray()))
    }
}

class RetrievalBudgetTest {
    @Test
    fun clipsTotalCharacters() {
        val hits = listOf(
            SearchHit("c1", "d1", "a".repeat(4000), 1.0),
            SearchHit("c2", "d1", "b".repeat(4000), 0.5),
        )
        val clipped = RetrievalBudget.clip(hits, maxChars = 5000)
        assertEquals(2, clipped.size)
        assertEquals(4000, clipped[0].text.length)
        assertEquals(1000, clipped[1].text.length)
    }
}

class FileBlobSinkTest {
    @Test
    fun inventoryCountsUnknownFilesButOnlyReturnsHashesUnderMatchingParents(@TempDir tmp: Path) {
        val sink = FileBlobSink(tmp.toFile())
        val other = FileBlobSink(tmp.resolve(".").toFile())
        val shard = tmp.resolve("aa").toFile().also { it.mkdirs() }
        val canonical = "a".repeat(64)
        val misplaced = "b".repeat(64)
        val payload = "local synthetic payload".toByteArray()
        tmp.resolve("note").writeBytes(ByteArray(3))
        shard.resolve(canonical).writeBytes(ByteArray(5))
        shard.resolve(misplaced).writeBytes(ByteArray(7))
        shard.resolve("aa" + "B".repeat(62)).writeBytes(ByteArray(11))
        shard.resolve("a".repeat(63)).writeBytes(ByteArray(13))
        shard.resolve("$canonical-456.tmp").writeBytes(ByteArray(17))
        shard.resolve("$misplaced-789.tmp").writeBytes(ByteArray(19))
        val nested = shard.resolve("ignored").also { it.mkdirs() }
        nested.resolve("nested").writeBytes(ByteArray(23))

        val initial = sink.storedHashes()
        assertEquals(setOf(canonical), initial)
        assertEquals(75L, other.allocatedBytes())
        val added = other.put(payload, "text/plain")
        assertEquals(setOf(canonical, added.sha256), sink.storedHashes())
        assertEquals(75L + payload.size, sink.allocatedBytes())
        assertEquals(setOf(canonical), initial)
        assertEquals(17L, other.removeTemporaryFiles())
        assertEquals(58L + payload.size, sink.allocatedBytes())
        assertTrue(shard.resolve("$misplaced-789.tmp").isFile)
        assertTrue(sink.remove(added.sha256))
        assertEquals(setOf(canonical), other.storedHashes())
        assertEquals(58L, other.allocatedBytes())
    }

    @Test
    fun scanMatchesPreviousDepthAndParentRulesEvenForAnUnusualRootName(@TempDir tmp: Path) {
        val root = tmp.resolve("aa").toFile().also { it.mkdirs() }
        // The inventory has always matched the immediate parent name, including at the root.
        val direct = "a".repeat(64)
        root.resolve(direct).writeBytes(ByteArray(5))
        val nested = root.resolve("00").also { it.mkdirs() }
        nested.resolve("0".repeat(64)).writeBytes(ByteArray(7))
        nested.resolve("0".repeat(65)).writeBytes(ByteArray(11))
        nested.resolve("00" + "x".repeat(62)).writeBytes(ByteArray(13))
        val sink = FileBlobSink(root)
        assertEquals(setOf(direct, "0".repeat(64)), sink.storedHashes())
        assertEquals(36L, sink.allocatedBytes())
    }

    @Test
    fun emptyAndMultiShardInventoriesMatchByteCountsAcrossHandles(@TempDir tmp: Path) {
        val root = tmp.resolve("cas").toFile()
        val sink = FileBlobSink(root)
        val reader = FileBlobSink(root)
        assertTrue(reader.storedHashes().isEmpty())
        assertEquals(0L, sink.allocatedBytes())
        val hashes = linkedSetOf<String>()
        var total = 0L
        for (i in 1..64) {
            val bytes = ByteArray(i) { i.toByte() }
            val written = sink.put(bytes, "application/octet-stream")
            total += i
            hashes += written.sha256
        }
        assertTrue(hashes.map { it.take(2) }.distinct().size > 1)
        assertEquals(total, reader.allocatedBytes())
        assertEquals(hashes, reader.storedHashes())
        assertEquals(hashes.first(), reader.put(byteArrayOf(1), "application/octet-stream").sha256)
        assertEquals(total, sink.allocatedBytes())
        assertEquals(hashes, sink.storedHashes())
    }

    @Test
    fun handlesShareIdempotentLeasesAndRejectInvalidHashes(@TempDir tmp: Path) {
        val first = FileBlobSink(tmp.toFile())
        val second = FileBlobSink(tmp.resolve(".").toFile())
        val blob = first.put("protected bytes".toByteArray(), "text/plain")
        val lease = first.protect(blob.sha256)
        assertTrue(blob.sha256 in second.protectedHashes())
        assertTrue(!second.remove(blob.sha256))
        lease.close()
        lease.close()
        assertTrue(second.remove(blob.sha256))
        assertEquals(0L, first.allocatedBytes())
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) { first.get("../private") }
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) { first.protect("x") }
    }

    @Test
    fun temporaryCleanupOnlyRemovesItsOwnInterruptedWrites(@TempDir tmp: Path) {
        val sink = FileBlobSink(tmp.toFile())
        val dir = tmp.resolve("aa").toFile().also { it.mkdirs() }
        java.io.File(dir, "${"a".repeat(64)}-123.tmp").writeBytes(ByteArray(10))
        val unknown = java.io.File(dir, "keep.tmp").also { it.writeBytes(ByteArray(20)) }
        assertEquals(10L, sink.removeTemporaryFiles())
        assertTrue(unknown.exists())
        assertEquals(20L, sink.allocatedBytes())
    }
    @Test
    fun replacesCorruptExistingBlob(@TempDir tmp: Path) {
        val sink = FileBlobSink(tmp.toFile())
        val payload = "hello-cas".toByteArray()
        val first = sink.put(payload, "text/plain")
        val dest = tmp.resolve(first.sha256.take(2)).resolve(first.sha256)
        dest.writeBytes("CORRUPT".toByteArray())
        val second = sink.put(payload, "text/plain")
        assertEquals(first.sha256, second.sha256)
        assertTrue(dest.readBytes().contentEquals(payload))
    }
}
