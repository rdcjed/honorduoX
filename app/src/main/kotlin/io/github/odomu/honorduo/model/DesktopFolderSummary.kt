package io.github.odomu.honorduo.model

import android.database.Cursor
import android.net.Uri
import org.json.JSONObject

/** Only geometry and counts leave this collector. Never decode titles, intents or icon blobs. */
internal object DesktopFolderSummary {
    private val fields = listOf("_id", "itemType", "container", "screen", "cellX", "cellY", "spanX", "spanY")
    val projection get() = fields.toTypedArray()

    fun archive(payload: JSONObject): String {
        val grid = payload.getString("grid")
        val tables = payload.getJSONArray("tables")
        val table = (0 until tables.length()).asSequence().map(tables::getJSONObject)
            .first { Uri.parse(it.getString("uri")).lastPathSegment == "favorites$grid" }
        val columns = table.getJSONArray("columns")
        val names = (0 until columns.length()).map(columns::getString)
        val rows = table.getJSONArray("rows")
        val summary = Collector()
        val indexes = fields.map(names::indexOf)
        if (-1 in indexes) return "$grid，共${rows.length()}条，缺少文件夹布局字段"
        for (i in 0 until rows.length()) {
            val row = rows.getJSONArray(i)
            summary.add { field ->
                val value = row.optJSONObject(indexes[field])
                (value?.optString("i")?.ifEmpty { value.optString("s") })?.toLongOrNull()
            }
        }
        return "$grid，共${rows.length()}条，${summary.describe()}"
    }

    fun live(cursor: Cursor): String {
        val indexes = fields.map(cursor::getColumnIndexOrThrow)
        val summary = Collector()
        while (cursor.moveToNext()) {
            summary.add { field ->
                val index = indexes[field]
                if (cursor.isNull(index)) null else cursor.getLong(index)
            }
        }
        return "共${cursor.count}条，${summary.describe()}"
    }

    private data class Card(val id: Long, val screen: Long?, val x: Long?, val y: Long?, val w: Long?, val h: Long?) {
        val wide get() = w != null && h != null && w > h
    }

    private class Collector {
        private var standard = 0
        private val cards = mutableListOf<Card>()
        private val children = mutableMapOf<Long, Int>()

        inline fun add(number: (Int) -> Long?) {
            val container = number(2) ?: return
            if (container >= 0) children[container] = (children[container] ?: 0) + 1
            if (container != -100L) return // Home screen, excluding the dock and drawer.
            when (number(1)) {
                2L -> standard++
                10L -> cards += Card(number(0) ?: return, number(3), number(4), number(5), number(6), number(7))
            }
        }

        fun describe(): String = buildString {
            append("普通文件夹$standard 个，卡片文件夹${cards.size} 个，其中横向长条${cards.count { it.wide }} 个")
            // Bound the line for the launcher's 512-character log transport.
            for (card in cards.sortedByDescending { it.wide }) {
                val detail = "，#${card.id} 屏${card.screen} (${card.x},${card.y}) ${card.w}×${card.h} ${children[card.id] ?: 0}项"
                if (length + detail.length > 395) {
                    append("，其余略")
                    break
                }
                append(detail)
            }
        }
    }
}
