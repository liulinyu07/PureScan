package com.purescan.app.data

import com.purescan.app.engine.QuadPoints
import org.json.JSONArray
import org.json.JSONObject

enum class ScanFilter(val label: String, val shortLabel: String) {
    ORIGINAL("原图", "原图"),
    ENHANCE("增亮去阴影", "增亮"),
    BW_PRINT("黑白打印", "黑白"),
    GRAYSCALE("灰度文档", "灰度");

    companion object {
        fun fromName(name: String?): ScanFilter {
            return entries.firstOrNull { it.name == name } ?: ENHANCE
        }
    }
}

data class OcrLine(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("t", text)
        put("l", left.toDouble())
        put("tp", top.toDouble())
        put("r", right.toDouble())
        put("b", bottom.toDouble())
    }

    companion object {
        fun fromJson(obj: JSONObject): OcrLine = OcrLine(
            text = obj.optString("t", ""),
            left = obj.optDouble("l", 0.0).toFloat(),
            top = obj.optDouble("tp", 0.0).toFloat(),
            right = obj.optDouble("r", 0.0).toFloat(),
            bottom = obj.optDouble("b", 0.0).toFloat()
        )
    }
}

data class ScanPage(
    val id: String,
    val rawFileName: String,
    val processedFileName: String,
    val quad: QuadPoints,
    val rotationDeg: Int = 0,
    val filter: ScanFilter = ScanFilter.ENHANCE,
    val ocrText: String = "",
    val ocrLines: List<OcrLine> = emptyList(),
    val ocrImageWidth: Int = 0,
    val ocrImageHeight: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("rawFileName", rawFileName)
        put("processedFileName", processedFileName)
        put("rotationDeg", rotationDeg)
        put("filter", filter.name)
        put("ocrText", ocrText)
        put("ocrImageWidth", ocrImageWidth)
        put("ocrImageHeight", ocrImageHeight)
        put("quad", JSONArray().apply {
            quad.asList().forEach { pt ->
                put(JSONObject().apply {
                    put("x", pt.x.toDouble())
                    put("y", pt.y.toDouble())
                })
            }
        })
        put("ocrLines", JSONArray().apply {
            ocrLines.forEach { put(it.toJson()) }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject): ScanPage {
            val quadArr = obj.optJSONArray("quad")
            val quad = if (quadArr != null && quadArr.length() == 4) {
                val pts = (0 until 4).map { idx ->
                    val p = quadArr.getJSONObject(idx)
                    com.purescan.app.engine.PointF2(
                        p.optDouble("x", 0.0).toFloat(),
                        p.optDouble("y", 0.0).toFloat()
                    )
                }
                QuadPoints(pts[0], pts[1], pts[2], pts[3]).clamped()
            } else {
                QuadPoints.fullImage()
            }

            val linesArr = obj.optJSONArray("ocrLines")
            val lines = if (linesArr != null) {
                (0 until linesArr.length()).map { idx ->
                    OcrLine.fromJson(linesArr.getJSONObject(idx))
                }
            } else {
                emptyList()
            }

            return ScanPage(
                id = obj.getString("id"),
                rawFileName = obj.getString("rawFileName"),
                processedFileName = obj.getString("processedFileName"),
                quad = quad,
                rotationDeg = obj.optInt("rotationDeg", 0),
                filter = ScanFilter.fromName(obj.optString("filter")),
                ocrText = obj.optString("ocrText", ""),
                ocrLines = lines,
                ocrImageWidth = obj.optInt("ocrImageWidth", 0),
                ocrImageHeight = obj.optInt("ocrImageHeight", 0)
            )
        }
    }
}

data class ScanDocument(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pages: List<ScanPage>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("pages", JSONArray().apply {
            pages.forEach { put(it.toJson()) }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject): ScanDocument {
            val pagesArr = obj.optJSONArray("pages")
            val pages = if (pagesArr != null) {
                (0 until pagesArr.length()).map { idx ->
                    ScanPage.fromJson(pagesArr.getJSONObject(idx))
                }
            } else {
                emptyList()
            }
            return ScanDocument(
                id = obj.getString("id"),
                title = obj.optString("title", "未命名文档"),
                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                pages = pages
            )
        }
    }
}
