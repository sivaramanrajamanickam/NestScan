package app.neatscan.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Documents live in files/docs/<id>/ : doc.json + pages/<pageId>.jpg (untouched photos).
 * Nothing is ever uploaded anywhere.
 */
class Repository(private val context: Context) {
    private val root = File(context.filesDir, "docs").apply { mkdirs() }
    private val mutex = Mutex()
    private val _docs = MutableStateFlow<List<ScanDoc>>(emptyList())
    val docs: StateFlow<List<ScanDoc>> = _docs

    suspend fun load() = withContext(Dispatchers.IO) {
        val list = root.listFiles()?.mapNotNull { dir ->
            runCatching { Json.doc(JSONObject(File(dir, "doc.json").readText())) }.getOrNull()
        } ?: emptyList()
        _docs.value = list.sortedByDescending { it.updated }
    }

    fun get(id: String): ScanDoc? = _docs.value.firstOrNull { it.id == id }

    fun docDir(id: String) = File(root, id)
    fun pagesDir(id: String) = File(docDir(id), "pages").apply { mkdirs() }
    fun cacheDir(id: String) = File(context.cacheDir, "render/$id").apply { mkdirs() }

    fun originalFile(docId: String, pageId: String, back: Boolean = false) =
        File(pagesDir(docId), if (back) "${pageId}_back.jpg" else "$pageId.jpg")

    fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(16)

    fun defaultName(): String =
        "Scan " + SimpleDateFormat("d MMM yyyy, h.mm a", Locale.getDefault()).format(Date())

    suspend fun create(name: String = defaultName()): ScanDoc {
        val now = System.currentTimeMillis()
        val d = ScanDoc(newId(), name, now, now, emptyList())
        save(d)
        return d
    }

    suspend fun save(d: ScanDoc) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dir = docDir(d.id).apply { mkdirs() }
            val updated = d.copy(updated = System.currentTimeMillis())
            val tmp = File(dir, "doc.json.tmp")
            tmp.writeText(Json.doc(updated).toString())
            tmp.renameTo(File(dir, "doc.json"))
            val others = _docs.value.filter { it.id != d.id }
            _docs.value = (others + updated).sortedByDescending { it.updated }
        }
    }

    suspend fun update(id: String, f: (ScanDoc) -> ScanDoc): ScanDoc? {
        val d = get(id) ?: return null
        val n = f(d)
        save(n)
        return get(id)
    }

    suspend fun updatePage(docId: String, pageId: String, f: (ScanPage) -> ScanPage) = update(docId) { d ->
        d.copy(pages = d.pages.map { if (it.id == pageId) f(it).let { p -> p.copy(rev = p.rev + 1) } else it })
    }

    suspend fun delete(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            docDir(id).deleteRecursively()
            cacheDir(id).deleteRecursively()
            _docs.value = _docs.value.filter { it.id != id }
        }
    }

    suspend fun deletePage(docId: String, pageId: String) {
        update(docId) { d -> d.copy(pages = d.pages.filter { it.id != pageId }) }
        withContext(Dispatchers.IO) {
            originalFile(docId, pageId).delete()
            originalFile(docId, pageId, true).delete()
        }
    }

    suspend fun duplicate(id: String): ScanDoc? {
        val d = get(id) ?: return null
        val copy = d.copy(id = newId(), name = d.name + " (copy)", created = System.currentTimeMillis())
        withContext(Dispatchers.IO) {
            pagesDir(d.id).copyRecursively(pagesDir(copy.id), overwrite = true)
        }
        save(copy)
        return get(copy.id)
    }
}
