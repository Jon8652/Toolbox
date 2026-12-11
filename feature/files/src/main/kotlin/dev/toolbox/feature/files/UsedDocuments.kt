package dev.toolbox.feature.files

/** A document ID groups direct and tree links. Other picker results retain their exact URI identity. */
data class DocumentRef(val authority: String, val id: String?, val uri: String)
enum class DocumentRole { SOURCE, OUTPUT }
data class DocumentUse(val sources: List<DocumentRef>, val result: DocumentRef?, val time: Long)
data class UsedDocument(val references: List<DocumentRef>, val roles: Set<DocumentRole>, val lastUsed: Long)

/** Keep alternative direct/tree URIs only when each exact spelling occurs in history. */
fun usedDocuments(history: List<DocumentUse>): List<UsedDocument> {
    data class Entry(
        val time: Long,
        val refs: MutableSet<DocumentRef> = linkedSetOf(),
        val roles: MutableSet<DocumentRole> = linkedSetOf(),
    )
    val entries = linkedMapOf<Pair<String?, String>, Entry>()
    for (job in history.sortedByDescending { it.time }) {
        fun add(ref: DocumentRef, role: DocumentRole) {
            val key = if (ref.id == null) null to ref.uri else ref.authority to ref.id
            val entry = entries.getOrPut(key) { Entry(job.time) }
            entry.refs += ref
            entry.roles += role
        }
        job.sources.forEach { add(it, DocumentRole.SOURCE) }
        job.result?.let { add(it, DocumentRole.OUTPUT) }
    }
    return entries.values.map { UsedDocument(it.refs.toList(), it.roles.toSet(), it.time) }
}

data class UsedFileRow(val document: UsedDocument, val name: String, val mime: String?, val size: Long?,
                       val readableUri: String?, val loading: Boolean = false)

fun filterUsedFiles(files: List<UsedFileRow>, search: String, role: DocumentRole?): List<UsedFileRow> =
    files.filter { (role == null || role in it.document.roles) && it.name.contains(search.trim(), ignoreCase = true) }
