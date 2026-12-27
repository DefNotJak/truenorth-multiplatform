package com.truenorth.citizenshiptest.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.truenorth.citizenshiptest.data.ScorePoint

private const val PASS_PERCENT = 75
private const val LOW_PERCENT = 20
internal const val MAX_CHART_POINTS = 30
private val PassGreen = Color(0xFF2E7D32)
private val MissRed = Color(0xFFC62828)

/** One label per test, blank when it would repeat the date to its left. */
internal fun chartDateLabels(dates: List<String>): List<String> =
    dates.mapIndexed { index, date -> if (index > 0 && dates[index - 1] == date) "" else date }

/**
 * Whether a score goes under its dot. In a dip the line leaves upwards on both
 * sides, so a label above would sit on it. Near the bottom there is no room.
 */
internal fun scoreGoesBelow(percents: List<Int>, index: Int): Boolean {
    val score = percents[index]
    if (score < LOW_PERCENT) return false
    val neighbours = listOfNotNull(percents.getOrNull(index - 1), percents.getOrNull(index + 1))
    return neighbours.isNotEmpty() && neighbours.average() > score
}

internal fun scoreChartCaption(total: Int): String =
    if (total > MAX_CHART_POINTS) {
        "Your last $MAX_CHART_POINTS tests, newest on the right. The dashed line is the $PASS_PERCENT% pass mark."
    } else {
        "Newest test on the right. The dashed line is the $PASS_PERCENT% pass mark."
    }

@Composable
internal fun ScoreLineChart(history: List<ScorePoint>) {
    if (history.size < 2) {
        Text(
            text = "Take another practice test to see your score trend.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    val shown = history.takeLast(MAX_CHART_POINTS)
    val percents = shown.map { it.percent }
    val dates = shown.map { shortDate(it.timestampMillis) }

    val lineColor = MaterialTheme.colorScheme.outline
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val passColor = MaterialTheme.colorScheme.onSurfaceVariant
    val scoreStyle = MaterialTheme.typography.labelMedium.copy(
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold
    )
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = passColor)

    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val scoreLabels = remember(percents, scoreStyle, density) {
        percents.map { measurer.measure("$it%", scoreStyle) }
    }
    val dateLabels = remember(dates, axisStyle, density) {
        chartDateLabels(dates).map { measurer.measure(it, axisStyle) }
    }
    val axisLabels = remember(axisStyle, density) {
        listOf(0, 25, 50, 75, 100).map { it to measurer.measure("$it%", axisStyle) }
    }

    // Sizes come from the measured text, so a large system font makes the chart
    // roomier instead of making the labels collide.
    val gap = with(density) { 8.dp.toPx() }
    val dotRadius = with(density) { 5.dp.toPx() }
    val top = scoreLabels.maxOf { it.size.height } + gap + dotRadius
    val plotHeight = with(density) { 160.dp.toPx() }
    val chartHeight = top + plotHeight + gap + dateLabels.maxOf { it.size.height }
    val widestLabel = maxOf(scoreLabels.maxOf { it.size.width }, dateLabels.maxOf { it.size.width })
    val sidePadding = widestLabel / 2f
    val axisWidth = axisLabels.maxOf { it.second.size.width } + gap

    fun yFor(percent: Int): Float = top + plotHeight * (1f - percent / 100f)

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {
                    contentDescription = "Scores, oldest to newest: " +
                        shown.indices.joinToString(", ") { "${percents[it]}% on ${dates[it]}" }
                }
        ) {
            Canvas(
                modifier = Modifier
                    .width(with(density) { axisWidth.toDp() })
                    .height(with(density) { chartHeight.toDp() })
            ) {
                axisLabels.forEach { (mark, label) ->
                    drawText(label, topLeft = Offset(0f, yFor(mark) - label.size.height / 2f))
                }
            }
            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val minimumWidth = (widestLabel + gap) * (shown.size - 1) + sidePadding * 2
                val chartWidth = maxOf(minimumWidth, constraints.maxWidth.toFloat())
                val scroll = rememberScrollState()
                // The newest test is the one people came to see.
                LaunchedEffect(shown.size, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                Canvas(
                    modifier = Modifier
                        .horizontalScroll(scroll)
                        .width(with(density) { chartWidth.toDp() })
                        .height(with(density) { chartHeight.toDp() })
                ) {
                    axisLabels.forEach { (mark, _) ->
                        val isPassMark = mark == PASS_PERCENT
                        drawLine(
                            color = if (isPassMark) passColor else gridColor,
                            start = Offset(0f, yFor(mark)),
                            end = Offset(size.width, yFor(mark)),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = if (isPassMark) {
                                PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                            } else null
                        )
                    }
                    val stepX = (size.width - sidePadding * 2) / (shown.size - 1)
                    val points = percents.mapIndexed { index, percent ->
                        Offset(sidePadding + stepX * index, yFor(percent))
                    }
                    for (i in 0 until points.size - 1) {
                        drawLine(
                            color = lineColor,
                            start = points[i],
                            end = points[i + 1],
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                    points.forEachIndexed { index, point ->
                        drawCircle(
                            color = if (percents[index] >= PASS_PERCENT) PassGreen else MissRed,
                            radius = dotRadius,
                            center = point
                        )
                        val score = scoreLabels[index]
                        val scoreY = if (scoreGoesBelow(percents, index)) {
                            point.y + dotRadius + 2.dp.toPx()
                        } else {
                            point.y - dotRadius - 2.dp.toPx() - score.size.height
                        }
                        drawText(score, topLeft = Offset(point.x - score.size.width / 2f, scoreY))
                        val date = dateLabels[index]
                        drawText(
                            date,
                            topLeft = Offset(point.x - date.size.width / 2f, top + plotHeight + gap)
                        )
                    }
                }
            }
        }
        Text(
            text = scoreChartCaption(history.size),
            style = MaterialTheme.typography.bodySmall,
            color = passColor,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** "Dec 27, 2026" without the year, which would not fit under a dot. */
private fun shortDate(millis: Long): String = formatDateLocal(millis).substringBefore(",")
