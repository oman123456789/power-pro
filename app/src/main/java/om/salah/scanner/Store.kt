package om.salah.scanner

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** مصدر نص الصفحة: طبقة نص في PDF (تُنقل كما هي) أو تعرّف ضوئي. */
enum class Source { PdfText, Ocr }

enum class PageState { Pending, Working, Done, Failed }

/**
 * صفحة: صورتها (إن وُجدت) ونصّها، والكلمات التي شكّ فيها المحرك.
 * [image] اسم ملف داخل مجلد المستند.
 */
data class Page(
    val image: String?,
    val pdfPage: Int = -1,
    val state: PageState = PageState.Pending,
    val source: Source = Source.Ocr,
    val text: String = "",
    val suspects: List<String> = emptyList(),
    val error: String? = null,
)

data class Doc(
    val id: String,
    val name: String,
    val created: Long,
    val pdf: String? = null,      // ملف PDF المنسوخ داخل مجلد المستند
    val pages: List<Page>,
) {
    val done get() = pages.count { it.state == PageState.Done || it.state == PageState.Failed }
    val finished get() = done == pages.size
    fun fullText() = pages.filter { it.state == PageState.Done }.joinToString("\n\n") { it.text.trim() }
}

/** المستندات محفوظة في الجهاز فقط: مجلد لكل مستند فيه doc.json وصور الصفحات. */
object Store {
    private val _docs = MutableStateFlow<List<Doc>>(emptyList())
    val docs: StateFlow<List<Doc>> = _docs
    private val lock = Mutex()
    private var loaded = false

    fun root(ctx: Context) = File(ctx.filesDir, "docs").apply { mkdirs() }
    fun dir(ctx: Context, id: String) = File(root(ctx), id).apply { mkdirs() }

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        _docs.value = (root(ctx).listFiles() ?: emptyArray()).mapNotNull { d ->
            runCatching { fromJson(JSONObject(File(d, "doc.json").readText())) }.getOrNull()
        }.map { doc ->
            // صفحة كانت قيد العمل حين أُغلق التطبيق: تعود للانتظار
            doc.copy(pages = doc.pages.map { if (it.state == PageState.Working) it.copy(state = PageState.Pending) else it })
        }.sortedByDescending { it.created }
    }

    fun get(id: String) = _docs.value.firstOrNull { it.id == id }

    fun newId(): String = UUID.randomUUID().toString().take(12)

    suspend fun put(ctx: Context, doc: Doc) = lock.withLock {
        _docs.value = (listOf(doc) + _docs.value.filter { it.id != doc.id }).sortedByDescending { it.created }
        save(ctx, doc)
    }

    suspend fun updatePage(ctx: Context, id: String, index: Int, f: (Page) -> Page) = lock.withLock {
        val d = _docs.value.firstOrNull { it.id == id } ?: return@withLock
        if (index !in d.pages.indices) return@withLock
        val nd = d.copy(pages = d.pages.toMutableList().also { it[index] = f(it[index]) })
        _docs.value = _docs.value.map { if (it.id == id) nd else it }
        save(ctx, nd)
    }

    suspend fun update(ctx: Context, id: String, f: (Doc) -> Doc) = lock.withLock {
        val d = _docs.value.firstOrNull { it.id == id } ?: return@withLock
        val nd = f(d)
        _docs.value = _docs.value.map { if (it.id == id) nd else it }
        save(ctx, nd)
    }

    suspend fun delete(ctx: Context, id: String) = lock.withLock {
        _docs.value = _docs.value.filter { it.id != id }
        File(root(ctx), id).deleteRecursively()
    }

    /** أول صفحة تنتظر الاستخراج، بترتيب المستندات من الأقدم. */
    fun nextPending(): Pair<Doc, Int>? {
        for (d in _docs.value.sortedBy { it.created }) {
            val i = d.pages.indexOfFirst { it.state == PageState.Pending }
            if (i >= 0) return d to i
        }
        return null
    }

    private fun save(ctx: Context, d: Doc) {
        val f = File(dir(ctx, d.id), "doc.json")
        val tmp = File(f.parentFile, "doc.json.tmp")
        tmp.writeText(toJson(d).toString())
        tmp.renameTo(f)
    }

    private fun toJson(d: Doc) = JSONObject().put("id", d.id).put("name", d.name).put("created", d.created).put("pdf", d.pdf)
        .put("pages", JSONArray().also { a ->
            d.pages.forEach { p ->
                a.put(JSONObject().put("image", p.image).put("pdfPage", p.pdfPage).put("state", p.state.name)
                    .put("source", p.source.name).put("text", p.text).put("error", p.error)
                    .put("suspects", JSONArray(p.suspects)))
            }
        })

    private fun fromJson(o: JSONObject): Doc {
        val a = o.getJSONArray("pages")
        val pages = (0 until a.length()).map { i ->
            val p = a.getJSONObject(i)
            val s = p.optJSONArray("suspects") ?: JSONArray()
            Page(
                image = p.optString("image").takeIf { it.isNotEmpty() && it != "null" },
                pdfPage = p.optInt("pdfPage", -1),
                state = PageState.valueOf(p.getString("state")),
                source = Source.valueOf(p.getString("source")),
                text = p.optString("text"),
                suspects = (0 until s.length()).map { s.getString(it) },
                error = p.optString("error").takeIf { it.isNotEmpty() && it != "null" },
            )
        }
        return Doc(o.getString("id"), o.getString("name"), o.getLong("created"),
            o.optString("pdf").takeIf { it.isNotEmpty() && it != "null" }, pages)
    }
}
