package com.amapilot.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import com.amapilot.navigation.LaneDir
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.laneDirsOf
import com.amapilot.navigation.laneSpecOf
import com.amapilot.navigation.resolveLaneHighlight
import com.amapilot.ui.theme.GmIcons
import kotlin.math.min
import kotlin.math.roundToInt

/** AA lanesImage 官方建议边框（dp）：500×74，超出按比例缩到框内。 */
private const val LANES_IMAGE_MAX_WIDTH_DP = 500f
private const val LANES_IMAGE_HEIGHT_DP = 74f
private const val LANE_CELL_WIDTH_DP = 64f
private const val LANE_ICON_DP = 44f
private const val LANE_SEPARATOR_WIDTH_DP = 2f
private const val LANE_SEPARATOR_HEIGHT_DP = 44f

/** 渲染密度（固定 2x）：CarIcon 由宿主缩放，与宿主 dpi 解耦，保证任何车机都清晰。 */
private const val RENDER_DENSITY = 2f

/**
 * 车道条位图（AA `Step.setLanesImage`，仪表盘/HUD 富显示**优先**消费的形态；须与结构化
 * 车道同时发送）。判定与配色与 [LaneRow] 完全同源（[resolveLaneHighlight] /
 * [laneSpecOf] / [laneCellKind]），用 Android Canvas 离屏渲染——Compose ImageVector
 * 无法脱离组合树渲染。透明底，尺寸遵循官方 500×74dp 边框，车道多时等比缩小。
 *
 * @param accent 推荐方向色（ARGB）
 * @param inactive 非推荐方向/分隔线色（ARGB）
 */
fun renderLaneBarBitmap(
    lanes: List<NaviSession.LaneCell>,
    active: LaneDir,
    slight: Boolean,
    linksToManeuver: Int,
    stepRemainMeters: Int,
    linkRemainMeters: Int,
    accent: Int,
    inactive: Int,
    density: Float = RENDER_DENSITY,
): Bitmap {
    val highlight = resolveLaneHighlight(
        lanes.map { it.actions }, active, lanes.map { it.recommended },
        linksToManeuver, stepRemainMeters, linkRemainMeters
    )
    val n = lanes.size.coerceAtLeast(1)
    val cellDp = min(LANE_CELL_WIDTH_DP, LANES_IMAGE_MAX_WIDTH_DP / n)
    val iconDp = min(LANE_ICON_DP, cellDp - 4f)
    val w = (n * cellDp * density).roundToInt()
    val h = (LANES_IMAGE_HEIGHT_DP * density).roundToInt()
    val bmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val accentColor = androidx.compose.ui.graphics.Color(accent)
    val inactiveColor = androidx.compose.ui.graphics.Color(inactive)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    lanes.forEachIndexed { i, cell ->
        // 车道间竖分隔线（LaneRowSeparator 默认实线，色 = inactive）
        if (i > 0) {
            val x = i * cellDp * density
            val sh = LANE_SEPARATOR_HEIGHT_DP * density
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = LANE_SEPARATOR_WIDTH_DP * density
            paint.color = inactive
            paint.strokeCap = Paint.Cap.BUTT
            c.drawLine(x, (h - sh) / 2f, x, (h + sh) / 2f, paint)
        }
        val cx = (i + 0.5f) * cellDp * density
        val cy = h / 2f
        val iconPx = (iconDp * density).roundToInt()
        val activeDirs = highlight.laneDirs.getOrElse(i) { emptySet() }
        when (laneCellKind(cell)) {
            LaneCellKind.BUS -> drawVector(
                c, GmIcons.Bus, iconPx, cx, cy, if (cell.recommended) accent else inactive
            )
            LaneCellKind.TIDAL -> drawVector(
                c, GmIcons.SwapVert, iconPx, cx, cy, if (cell.recommended) accent else inactive
            )
            LaneCellKind.VARIABLE -> drawVector(
                c, GmIcons.AutoRenew, iconPx, cx, cy, if (cell.recommended) accent else inactive
            )
            LaneCellKind.EMPTY -> Unit
            LaneCellKind.ARROWS -> drawLaneGlyph(
                c, laneSpecOf(laneDirsOf(cell.actions.toIntArray()), slight),
                activeDirs, accentColor, inactiveColor, iconPx, cx, cy
            )
        }
    }
    return bmp
}

/**
 * 单个复合车道箭头（[com.amapilot.navigation.LaneIconSpec] 部件 → Canvas）：层序/配色取
 * `resolvedParts`（与 Compose 版同源）；镜像 = viewport 级 scaleX(-1) + 平移，与
 * ImageVector group 变换一致；描边宽随图标尺寸等比。
 */
private fun drawLaneGlyph(
    c: Canvas,
    spec: com.amapilot.navigation.LaneIconSpec,
    activeDirs: Set<LaneDir>,
    accent: androidx.compose.ui.graphics.Color,
    inactive: androidx.compose.ui.graphics.Color,
    iconPx: Int,
    cx: Float,
    cy: Float,
) {
    val save = c.save()
    c.translate(cx - iconPx / 2f, cy - iconPx / 2f)
    val s = iconPx / 24f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    spec.resolvedParts(activeDirs, accent, inactive).forEach { (part, color) ->
        val path = PathParser.createPathFromPathData(part.d) ?: return@forEach
        val m = Matrix()
        // group 变换：mirror → x' = -x + (24 - dx)；否则 x' = x + dx
        m.setValues(
            floatArrayOf(
                if (part.mirror) -1f else 1f, 0f, if (part.mirror) 24f - part.dx else part.dx,
                0f, 1f, 0f,
                0f, 0f, 1f
            )
        )
        m.postScale(s, s)
        path.transform(m)
        if (part.fill) {
            paint.style = Paint.Style.FILL
            paint.color = color.toArgb()
            c.drawPath(path, paint)
        }
        if (part.stroke) {
            paint.style = Paint.Style.STROKE
            paint.color = color.toArgb()
            paint.strokeWidth = spec.strokeWidthOf(part) * s
            paint.strokeCap = Paint.Cap.BUTT
            paint.strokeJoin = Paint.Join.ROUND
            c.drawPath(path, paint)
        }
    }
    c.restoreToCount(save)
}

/** 单色 Material 字形（公交/潮汐/可变）位图化：遍历 ImageVector 节点树，全部按 [tint] 上色。 */
private fun drawVector(c: Canvas, v: ImageVector, sizePx: Int, cx: Float, cy: Float, tint: Int) {
    val save = c.save()
    c.translate(cx - sizePx / 2f, cy - sizePx / 2f)
    val s = sizePx / v.viewportWidth
    c.scale(s, s)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    drawGroup(c, v.root, tint, paint)
    c.restoreToCount(save)
}

/** VectorGroup 变换（与 Compose VectorPainter 同序）：平移 → 绕 pivot 旋转 → 绕 pivot 缩放。 */
private fun drawGroup(c: Canvas, g: VectorGroup, tint: Int, paint: Paint) {
    val save = c.save()
    c.translate(g.translationX, g.translationY)
    if (g.rotation != 0f) c.rotate(g.rotation, g.pivotX, g.pivotY)
    if (g.scaleX != 1f || g.scaleY != 1f) c.scale(g.scaleX, g.scaleY, g.pivotX, g.pivotY)
    for (node in g) {
        when (node) {
            is VectorGroup -> drawGroup(c, node, tint, paint)
            is VectorPath -> drawPath(c, node, tint, paint)
        }
    }
    c.restoreToCount(save)
}

private fun drawPath(c: Canvas, p: VectorPath, tint: Int, paint: Paint) {
    val path = toAndroidPath(p.pathData) ?: return
    path.fillType = if (p.pathFillType == PathFillType.EvenOdd) {
        Path.FillType.EVEN_ODD
    } else {
        Path.FillType.WINDING
    }
    if (p.fill != null) {
        paint.style = Paint.Style.FILL
        paint.color = tint
        c.drawPath(path, paint)
    }
    if (p.stroke != null) {
        paint.style = Paint.Style.STROKE
        paint.color = tint
        paint.strokeWidth = p.strokeLineWidth
        paint.strokeCap = when (p.strokeLineCap) {
            StrokeCap.Round -> Paint.Cap.ROUND
            StrokeCap.Square -> Paint.Cap.SQUARE
            else -> Paint.Cap.BUTT
        }
        paint.strokeJoin = when (p.strokeLineJoin) {
            StrokeJoin.Round -> Paint.Join.ROUND
            StrokeJoin.Bevel -> Paint.Join.BEVEL
            else -> Paint.Join.MITER
        }
        paint.strokeMiter = p.strokeLineMiter
        c.drawPath(path, paint)
    }
}

/**
 * Compose [PathNode] 列表 → [Path]：minSdk 26 没有 `Path.rXxx` 相对系列 API，手动跟踪
 * 当前点与上一控制点（反射曲线用）。ArcTo 不支持（当前字形未用到）→ 返回 null 跳过。
 */
private fun toAndroidPath(nodes: List<PathNode>): Path? {
    val path = Path()
    var cx = 0f
    var cy = 0f
    var pcx = 0f
    var pcy = 0f
    var lastCurve = false
    var sx = 0f
    var sy = 0f
    for (n in nodes) {
        when {
            n is PathNode.MoveTo -> {
                cx = n.x; cy = n.y; sx = cx; sy = cy; path.moveTo(cx, cy); lastCurve = false
            }
            n is PathNode.RelativeMoveTo -> {
                cx += n.dx; cy += n.dy; sx = cx; sy = cy; path.moveTo(cx, cy); lastCurve = false
            }
            n is PathNode.LineTo -> {
                cx = n.x; cy = n.y; path.lineTo(cx, cy); lastCurve = false
            }
            n is PathNode.RelativeLineTo -> {
                cx += n.dx; cy += n.dy; path.lineTo(cx, cy); lastCurve = false
            }
            n is PathNode.HorizontalTo -> {
                cx = n.x; path.lineTo(cx, cy); lastCurve = false
            }
            n is PathNode.RelativeHorizontalTo -> {
                cx += n.dx; path.lineTo(cx, cy); lastCurve = false
            }
            n is PathNode.VerticalTo -> {
                cy = n.y; path.lineTo(cx, cy); lastCurve = false
            }
            n is PathNode.RelativeVerticalTo -> {
                cy += n.dy; path.lineTo(cx, cy); lastCurve = false
            }
            n is PathNode.CurveTo -> {
                path.cubicTo(n.x1, n.y1, n.x2, n.y2, n.x3, n.y3)
                pcx = n.x2; pcy = n.y2; cx = n.x3; cy = n.y3; lastCurve = true
            }
            n is PathNode.RelativeCurveTo -> {
                val x1 = cx + n.dx1; val y1 = cy + n.dy1
                val x2 = cx + n.dx2; val y2 = cy + n.dy2
                cx += n.dx3; cy += n.dy3
                path.cubicTo(x1, y1, x2, y2, cx, cy)
                pcx = x2; pcy = y2; lastCurve = true
            }
            n is PathNode.ReflectiveCurveTo -> {
                val x1 = if (lastCurve) 2 * cx - pcx else cx
                val y1 = if (lastCurve) 2 * cy - pcy else cy
                path.cubicTo(x1, y1, n.x1, n.y1, n.x2, n.y2)
                pcx = n.x1; pcy = n.y1; cx = n.x2; cy = n.y2; lastCurve = true
            }
            n is PathNode.RelativeReflectiveCurveTo -> {
                val x1 = if (lastCurve) 2 * cx - pcx else cx
                val y1 = if (lastCurve) 2 * cy - pcy else cy
                val c2x = cx + n.dx1; val c2y = cy + n.dy1
                cx += n.dx2; cy += n.dy2
                path.cubicTo(x1, y1, c2x, c2y, cx, cy)
                pcx = c2x; pcy = c2y; lastCurve = true
            }
            n is PathNode.QuadTo -> {
                path.quadTo(n.x1, n.y1, n.x2, n.y2)
                pcx = n.x1; pcy = n.y1; cx = n.x2; cy = n.y2; lastCurve = true
            }
            n is PathNode.RelativeQuadTo -> {
                val x1 = cx + n.dx1; val y1 = cy + n.dy1
                cx += n.dx2; cy += n.dy2
                path.quadTo(x1, y1, cx, cy)
                pcx = x1; pcy = y1; lastCurve = true
            }
            n is PathNode.ReflectiveQuadTo -> {
                val x1 = if (lastCurve) 2 * cx - pcx else cx
                val y1 = if (lastCurve) 2 * cy - pcy else cy
                path.quadTo(x1, y1, n.x, n.y)
                pcx = x1; pcy = y1; cx = n.x; cy = n.y; lastCurve = true
            }
            n is PathNode.RelativeReflectiveQuadTo -> {
                val x1 = if (lastCurve) 2 * cx - pcx else cx
                val y1 = if (lastCurve) 2 * cy - pcy else cy
                cx += n.dx; cy += n.dy
                path.quadTo(x1, y1, cx, cy)
                pcx = x1; pcy = y1; lastCurve = true
            }
            n == PathNode.Close -> {
                path.close(); cx = sx; cy = sy; lastCurve = false
            }
            else -> return null
        }
    }
    return path
}
