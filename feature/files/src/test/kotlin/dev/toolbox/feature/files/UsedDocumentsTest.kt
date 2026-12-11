package dev.toolbox.feature.files

import org.junit.Assert.*
import org.junit.Test

class UsedDocumentsTest {
    private fun ref(id: String, uri: String = "doc/$id", authority: String = "local") = DocumentRef(authority, id, uri)
    @Test fun mergesOnlyIdenticalProviderDocumentsAndKeepsLatestRoleAndOrder() {
        val file = ref("A")
        val child = ref("A", "tree/foo/doc/A")
        val other = ref("A", authority = "other")
        val docs = usedDocuments(listOf(DocumentUse(listOf(other), file, 2), DocumentUse(listOf(child, child), ref("B"), 4)))
        assertEquals(listOf(child, ref("B"), other), docs.map { it.references.first() })
        assertEquals(listOf(child, file), docs.first().references)
        assertEquals(4L, docs.first().lastUsed)
        assertEquals(setOf(DocumentRole.OUTPUT, DocumentRole.SOURCE), docs.first().roles)
        assertEquals(setOf(DocumentRole.SOURCE), docs.last().roles)
    }
    @Test fun emptyJobsProduceNoFiles() = assertTrue(usedDocuments(listOf(DocumentUse(emptyList(), null, 0))).isEmpty())
    @Test fun opaquePickerUrisStayDistinctFromDocumentIdsAndEachOther() {
        val uri = "content://vendor.provider/files/item?revision=1"
        val original = DocumentRef("vendor.provider", null, uri)
        val revised = original.copy(uri = uri.replace("revision=1", "revision=2"))
        val other = DocumentRef("vendor.provider", uri, "content://vendor.provider/document/encoded-id")
        val files = usedDocuments(listOf(DocumentUse(listOf(original, revised, other), original, 1)))
        assertEquals(3, files.size)
        assertEquals(setOf(DocumentRole.SOURCE, DocumentRole.OUTPUT), files.first().roles)
    }
    @Test fun searchMatchesNamesAndRoleTogetherIncludingUnavailableRecords() {
        val docs = usedDocuments(listOf(DocumentUse(listOf(ref("1")), ref("2"), 2)))
        val rows = docs.mapIndexed { i, doc -> UsedFileRow(doc, listOf("Take.WAV", "Take.mp3")[i], null, null, null) }
        assertEquals(rows, filterUsedFiles(rows, " TAKe ", null))
        assertEquals(listOf(rows[0]), filterUsedFiles(rows, ".wav", DocumentRole.SOURCE))
        assertTrue(filterUsedFiles(rows, ".wav", DocumentRole.OUTPUT).isEmpty())
    }
}
