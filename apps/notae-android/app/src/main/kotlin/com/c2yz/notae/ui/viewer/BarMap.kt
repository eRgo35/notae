package com.c2yz.notae.ui.viewer

import com.c2yz.notae.platform.LibraryTextReader
import org.json.JSONException
import org.json.JSONObject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

/** A bar on a line of a drawing: its number and where it runs, as fractions of the line's page width. */
internal data class BarSpan(val bar: Int, val from: Float, val to: Float)

/** Where a bar is shown: the line (page) of the drawing and its span there. */
internal data class BarPlace(val line: Int, val from: Float, val to: Float) {
    val centre: Float get() = (from + to) / 2f
}

/**
 * A drawing's bar map (`modern-<width>.bars.json`, docs/package-format.md "Bar maps"): the bars of each line, left to
 * right. A bar split by a line break is on both lines with the same number.
 */
internal class BarMap(internal val lines: List<List<BarSpan>>) {
    /** The bar at [x], a fraction of line [line]'s width: the one whose span holds it, else the nearest; null on a line without bars. */
    fun barAt(line: Int, x: Float): Int? {
        val bars = lines.getOrNull(line).orEmpty()
        return (bars.firstOrNull { x >= it.from && x <= it.to } ?: bars.minByOrNull { minOf(abs(x - it.from), abs(x - it.to)) })?.bar
    }

    /** Where [bar] shows: the first line holding it; null when this drawing has no such bar. */
    fun placeOf(bar: Int): BarPlace? {
        lines.forEachIndexed { line, bars -> bars.firstOrNull { it.bar == bar }?.let { return BarPlace(line, it.from, it.to) } }
        return null
    }
}

/** The bar maps of drawings shown one after another, each with its lines' count, as one; a drawing without one has no bars. */
internal fun joinBarMaps(maps: List<Pair<BarMap?, Int>>): BarMap =
    BarMap(maps.flatMap { (map, count) -> List(count) { map?.lines?.getOrNull(it).orEmpty() } })

/** The bar map in the library's file [path]; null when it is missing or not one. */
internal suspend fun readBarMap(readText: LibraryTextReader, treeUri: String, path: String): BarMap? = try {
    parseBarMap(readText(treeUri, path))
} catch (failure: CancellationException) {
    throw failure
} catch (_: Exception) {
    null
}

/** A bar map from its file's [text]; null for anything that is not one. */
internal fun parseBarMap(text: String): BarMap? = try {
    val lines = JSONObject(text).getJSONArray("lines")
    BarMap(
        List(lines.length()) { at ->
            val bars = lines.getJSONArray(at)
            List(bars.length()) { index ->
                val bar = bars.getJSONObject(index)
                BarSpan(bar.getInt("bar"), bar.getDouble("from").toFloat(), bar.getDouble("to").toFloat())
            }
        },
    )
} catch (_: JSONException) {
    null
}
