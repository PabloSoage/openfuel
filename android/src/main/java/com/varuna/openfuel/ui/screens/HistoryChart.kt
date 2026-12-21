package com.varuna.openfuel.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.varuna.openfuel.R
import com.varuna.openfuel.data.PricePoint
import com.varuna.openfuel.util.Format
import java.time.LocalDate

/**
 * A line per series; days missing for longer than [gapDays] are gaps, not interpolations.
 * [reference] (the national average, say) is drawn thinner, behind [points].
 */
@Composable
fun HistoryChart(
    points: List<PricePoint>,
    modifier: Modifier,
    reference: List<PricePoint> = emptyList(),
    gapDays: Int = 1,
) {
    val line = MaterialTheme.colorScheme.primary
    val second = MaterialTheme.colorScheme.outline
    val grid = MaterialTheme.colorScheme.outlineVariant
    val all = points + reference
    val min = all.minOf { it.price }
    val max = all.maxOf { it.price }
    val first = all.minOf { it.day }
    val last = all.maxOf { it.day }
    val spanDays = (last.toEpochDay() - first.toEpochDay()).coerceAtLeast(1)
    val range = (max - min).takeIf { it > 1e-9 } ?: 0.01
    val years = last.year - first.year >= 2
    val long = spanDays > 60

    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.history_max, Format.price(max)), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.history_min, Format.price(min)), style = MaterialTheme.typography.labelSmall)
        }
        Canvas(modifier) {
            val padding = 6.dp.toPx()
            val w = size.width - 2 * padding
            val h = size.height - 2 * padding
            fun x(day: LocalDate) = padding + w * (day.toEpochDay() - first.toEpochDay()) / spanDays.toFloat()
            fun y(price: Double) = padding + h * (1f - ((price - min) / range).toFloat())

            drawLine(grid, Offset(padding, y(max)), Offset(size.width - padding, y(max)))
            drawLine(grid, Offset(padding, y(min)), Offset(size.width - padding, y(min)))
            if (reference.isNotEmpty()) series(reference, second, 1.5f, gapDays, ::x, ::y)
            if (points.isNotEmpty()) {
                series(points, line, 2f, gapDays, ::x, ::y)
                val end = points.last()
                drawCircle(line, radius = 4.dp.toPx(), center = Offset(x(end.day), y(end.price)))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            val label = { d: LocalDate -> if (years) d.year.toString() else if (long) d.format(DAY_YEAR) else Format.day(d) }
            Text(label(first), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            Text(label(last), style = MaterialTheme.typography.labelSmall)
        }
    }
}

private val DAY_YEAR = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yy")

private fun DrawScope.series(
    points: List<PricePoint>,
    color: Color,
    widthDp: Float,
    gapDays: Int,
    x: (LocalDate) -> Float,
    y: (Double) -> Float,
) {
    val path = Path()
    var previousDay: Long? = null
    points.forEach { p ->
        val d = p.day.toEpochDay()
        val previous = previousDay
        if (previous == null || d - previous > gapDays) path.moveTo(x(p.day), y(p.price)) else path.lineTo(x(p.day), y(p.price))
        previousDay = d
    }
    drawPath(path, color, style = Stroke(width = widthDp * density))
}
