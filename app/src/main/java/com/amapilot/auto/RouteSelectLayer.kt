package com.amapilot.auto

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import com.amap.api.maps.model.LatLng

private const val ROUTE_BLUE = 0xFF4EA0FF.toInt()
private const val ROUTE_MUTED = 0xFF879BB5.toInt()
private const val BADGE_BLUE = 0xFF245BC3.toInt()
private const val BADGE_BORDER = 0xFF8A93A6.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()

/** MWCT 选路地图：共用段只画一次；预览高亮覆盖所选路线的完整行程。 */
@Composable
internal fun SelectGraphicsLayer(badgeBg: Int, badgeText: Int) {
    val graphics by CarMapControl.selectGraphics.collectAsState()
    val cameraTick by CarMapControl.cameraTick.collectAsState()
    val selectedId by CarMapControl.previewRouteId.collectAsState()
    val density = LocalDensity.current.density
    val metrics = CarMapControl.metrics.value
    val hostArea = CarMapControl.hostVisibleArea.value
    val data = graphics ?: return
    val projected = remember(data, cameraTick) {
        val projection = CarMapControl.routeProjection()
        val cache = mutableMapOf<LatLng, Offset?>()
        fun project(points: List<LatLng>): List<List<Offset>> = buildList {
            var line = mutableListOf<Offset>()
            for (coordinate in points) {
                val point = if (cache.containsKey(coordinate)) cache[coordinate] else {
                    projection?.invoke(coordinate)
                        .also { cache[coordinate] = it }
                }
                if (point == null) {
                    if (line.size > 1) add(line)
                    line = mutableListOf()
                } else if (point != line.lastOrNull()) {
                    line += point
                }
            }
            if (line.size > 1) add(line)
        }
        val runs = data.runs.flatMap { run -> project(run.points).map { ScreenRun(it, run.routeIds) } }
        val fullPaths = data.paths.mapValues { (_, points) -> screenPath(project(points)) }
        ProjectedRoutes(runs, fullPaths)
    }
    val badges = remember(projected, metrics, hostArea, density) {
        val gap = 4f * density
        val viewport = routeSelectViewport(metrics, data.routeIds.size, density, hostArea)
        val bounds = RectF(
            viewport.left + gap, viewport.top + gap, viewport.right - gap, viewport.bottom - gap,
        )
        routeBadges(data.routeIds, projected.runs, bounds, density)
    }
    Canvas(Modifier.fillMaxSize()) {
        val native = drawContext.canvas.nativeCanvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        paint.color = if (selectedId == null) ROUTE_BLUE else ROUTE_MUTED
        paint.strokeWidth = 7f * density
        native.drawPath(projected.shared, paint)
        paint.strokeWidth = 9f * density
        native.drawPath(projected.branches, paint)
        projected.fullPaths[selectedId]?.let { path ->
            paint.color = WHITE
            paint.strokeWidth = 17f * density
            native.drawPath(path, paint)
            paint.color = ROUTE_BLUE
            paint.strokeWidth = 11f * density
            native.drawPath(path, paint)
        }

        paint.textSize = 18f * density
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        for (badge in badges) {
            val active = badge.routeId == selectedId
            paint.style = Paint.Style.FILL
            paint.color = if (active) BADGE_BLUE else badgeBg
            native.drawPath(badge.shape, paint)
            if (!active) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.5f * density
                paint.color = BADGE_BORDER
                native.drawPath(badge.shape, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = if (active) WHITE else badgeText
            val baseline = badge.body.centerY() - (paint.ascent() + paint.descent()) / 2
            native.drawText(badge.label, badge.body.centerX(), baseline, paint)
        }
    }
}

private class ProjectedRoutes(val runs: List<ScreenRun>, val fullPaths: Map<Int, Path>) {
    val shared = screenPath(runs.filter { it.routeIds.size > 1 }.map { it.points })
    val branches = screenPath(runs.filter { it.routeIds.size == 1 }.map { it.points })
}

/** 屏幕像素只用于绘图和气泡避让，不参与道路合并。 */
private class ScreenRun(val points: List<Offset>, val routeIds: Set<Int>) {
    private val distances = FloatArray(points.size).apply {
        for (i in 1 until size) this[i] = this[i - 1] + (points[i] - points[i - 1]).getDistance()
    }
    val length = distances.last()

    fun at(fraction: Float): Offset {
        val distance = length * fraction
        val i = distances.binarySearch(distance).let { if (it >= 0) it else -it - 1 }
            .coerceIn(1, distances.lastIndex)
        val start = distances[i - 1]
        return points[i - 1] + (points[i] - points[i - 1]) * ((distance - start) / (distances[i] - start))
    }
}

/** 将多个独立线条合成一次描边；顶点保留真实路线的转角。 */
private fun screenPath(lines: List<List<Offset>>): Path = Path().apply {
    for (line in lines) {
        moveTo(line.first().x, line.first().y)
        for (i in 1..line.lastIndex) lineTo(line[i].x, line[i].y)
    }
}

private data class RouteBadge(val routeId: Int, val label: String, val body: RectF, val shape: Path)

/** 先尝试最长的独有分支，找不到可见位置再回退到共用段。 */
private fun routeBadges(
    routeIds: List<Int>,
    runs: List<ScreenRun>,
    bounds: RectF,
    density: Float,
): List<RouteBadge> = buildList {
    val occupied = mutableListOf<RectF>()
    val width = 34f * density
    val height = 29f * density
    val tip = 11f * density
    val gap = 4f * density
    val fractions = listOf(0.5f, 0.33f, 0.67f, 0.17f, 0.83f, 0.06f, 0.94f)
    for ((index, id) in routeIds.withIndex()) {
        val candidates = runs.filter { id in it.routeIds }
            .sortedWith(compareBy<ScreenRun> { it.routeIds.size }.thenByDescending { it.length })
        val badge = candidates.firstNotNullOfOrNull { run ->
            fractions.firstNotNullOfOrNull fractionLoop@ { fraction ->
                val point = run.at(fraction)
                if (!bounds.contains(point.x, point.y)) return@fractionLoop null
                val x = point.x
                val y = point.y
                val boxes = listOf(
                    RectF(x - width / 2, y - tip - height, x + width / 2, y - tip),
                    RectF(x + tip, y - height / 2, x + tip + width, y + height / 2),
                    RectF(x - tip - width, y - height / 2, x - tip, y + height / 2),
                    RectF(x - width / 2, y + tip, x + width / 2, y + tip + height),
                )
                boxes.firstNotNullOfOrNull boxLoop@ { box ->
                    val area = RectF(box).apply { union(x, y); inset(-gap, -gap) }
                    if (!bounds.contains(area) || occupied.any { RectF.intersects(it, area) }) {
                        return@boxLoop null
                    }
                    occupied += area
                    RouteBadge(id, "${index + 1}", box, pointedBadge(box, point, 7f * density))
                }
            }
        }
        if (badge != null) add(badge)
    }
}

/** 圆角矩形与指向路线的尖角结合，描边沿外轮廓走。 */
private fun pointedBadge(body: RectF, anchor: Offset, radius: Float): Path = Path().apply {
    addRoundRect(body, radius, radius, Path.Direction.CW)
    val dx = anchor.x - body.centerX()
    val dy = anchor.y - body.centerY()
    val triangle = Path().apply {
        moveTo(anchor.x, anchor.y)
        if (kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
            val y = if (dy < 0) body.top + 1 else body.bottom - 1
            lineTo(anchor.x - radius, y)
            lineTo(anchor.x + radius, y)
        } else {
            val x = if (dx < 0) body.left + 1 else body.right - 1
            lineTo(x, anchor.y - radius)
            lineTo(x, anchor.y + radius)
        }
        close()
    }
    op(triangle, Path.Op.UNION)
}
