package app.neatscan.data

import app.neatscan.core.Adjust
import app.neatscan.core.FillMode
import app.neatscan.core.Filter
import app.neatscan.core.PageParams
import app.neatscan.core.Pt
import app.neatscan.core.Quad
import app.neatscan.core.TidyOptions
import org.json.JSONArray
import org.json.JSONObject

enum class PageKind { NORMAL, ID_CARD }

/** A highlighter or pen stroke, in normalised coordinates of the finished page. */
data class Stroke(val color: Int, val width: Float, val points: List<Pt>, val pen: Boolean = false)

data class ScanPage(
    val id: String,
    val kind: PageKind = PageKind.NORMAL,
    val params: PageParams = PageParams(),
    /** ID cards: the back side (its own photo + edits). */
    val backParams: PageParams? = null,
    val hasBack: Boolean = false,
    val strokes: List<Stroke> = emptyList(),
    /** Bumped on every edit so previews know to refresh. */
    val rev: Int = 0,
)

data class ScanDoc(
    val id: String,
    val name: String,
    val created: Long,
    val updated: Long,
    val pages: List<ScanPage>,
)

object Json {
    fun doc(d: ScanDoc): JSONObject = JSONObject().apply {
        put("id", d.id); put("name", d.name); put("created", d.created); put("updated", d.updated)
        put("pages", JSONArray().apply { d.pages.forEach { put(page(it)) } })
    }

    fun doc(o: JSONObject): ScanDoc = ScanDoc(
        id = o.getString("id"),
        name = o.optString("name", "Scan"),
        created = o.optLong("created"),
        updated = o.optLong("updated"),
        pages = o.optJSONArray("pages")?.let { a -> List(a.length()) { page(a.getJSONObject(it)) } } ?: emptyList(),
    )

    fun page(p: ScanPage): JSONObject = JSONObject().apply {
        put("id", p.id); put("kind", p.kind.name); put("params", params(p.params))
        p.backParams?.let { put("back", params(it)) }
        put("hasBack", p.hasBack); put("rev", p.rev)
        put("strokes", JSONArray().apply {
            p.strokes.forEach { s ->
                put(JSONObject().apply {
                    put("c", s.color); put("w", s.width.toDouble()); put("pen", s.pen)
                    put("p", JSONArray().apply { s.points.forEach { put(it.x); put(it.y) } })
                })
            }
        })
    }

    fun page(o: JSONObject): ScanPage = ScanPage(
        id = o.getString("id"),
        kind = enumOr(o.optString("kind"), PageKind.NORMAL),
        params = params(o.optJSONObject("params") ?: JSONObject()),
        backParams = o.optJSONObject("back")?.let { params(it) },
        hasBack = o.optBoolean("hasBack"),
        rev = o.optInt("rev"),
        strokes = o.optJSONArray("strokes")?.let { a ->
            List(a.length()) { i ->
                val s = a.getJSONObject(i)
                val pa = s.getJSONArray("p")
                Stroke(s.getInt("c"), s.getDouble("w").toFloat(), List(pa.length() / 2) { Pt(pa.getDouble(it * 2), pa.getDouble(it * 2 + 1)) }, s.optBoolean("pen"))
            }
        } ?: emptyList(),
    )

    fun params(p: PageParams): JSONObject = JSONObject().apply {
        p.quad?.let { put("quad", pts(it.points)) }
        p.outline?.let { put("outline", pts(it)) }
        put("rot", p.rotation); put("skew", p.skew); put("flatten", p.flatten)
        put("filter", p.filter.name)
        put("adj", JSONArray().apply { put(p.adjust.brightness); put(p.adjust.contrast); put(p.adjust.sharpness); put(p.adjust.clarity) })
        put("fill", p.fill.name); put("fillColor", p.fillColor)
        p.tidy?.let { t ->
            put("tidy", JSONObject().apply {
                put("straighten", t.straighten); put("alignLeft", t.alignLeft); put("even", t.evenSpacing)
                put("ruled", t.removeRuledLines); put("spacing", t.spacing)
            })
        }
        p.forcedAspect?.let { put("aspect", it) }
    }

    fun params(o: JSONObject): PageParams {
        val adj = o.optJSONArray("adj")
        return PageParams(
            quad = o.optJSONArray("quad")?.let { readPts(it) }?.takeIf { it.size == 4 }?.let { Quad(it[0], it[1], it[2], it[3]) },
            outline = o.optJSONArray("outline")?.let { readPts(it) },
            rotation = o.optInt("rot"),
            skew = o.optDouble("skew", 0.0),
            flatten = o.optBoolean("flatten", false),
            filter = enumOr(o.optString("filter"), Filter.AUTO),
            adjust = if (adj != null && adj.length() == 4) Adjust(adj.getDouble(0), adj.getDouble(1), adj.getDouble(2), adj.getDouble(3)) else Adjust(),
            fill = enumOr(o.optString("fill"), FillMode.SMART),
            fillColor = o.optInt("fillColor", 0xFFFFFFFF.toInt()),
            tidy = o.optJSONObject("tidy")?.let { t ->
                TidyOptions(t.optBoolean("straighten", true), t.optBoolean("alignLeft", true), t.optBoolean("even", true), t.optBoolean("ruled", true), t.optDouble("spacing", 1.0))
            },
            forcedAspect = if (o.has("aspect")) o.getDouble("aspect") else null,
        )
    }

    private fun pts(list: List<Pt>) = JSONArray().apply { list.forEach { put(round(it.x)); put(round(it.y)) } }
    private fun round(v: Double) = Math.round(v * 100000.0) / 100000.0
    private fun readPts(a: JSONArray) = List(a.length() / 2) { Pt(a.getDouble(it * 2), a.getDouble(it * 2 + 1)) }

    inline fun <reified T : Enum<T>> enumOr(name: String?, def: T): T =
        runCatching { enumValueOf<T>(name ?: "") }.getOrDefault(def)
}
