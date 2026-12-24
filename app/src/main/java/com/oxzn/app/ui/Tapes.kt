package com.oxzn.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oxzn.app.Job
import com.oxzn.app.JobState

@Composable
fun Tapes(jobs: List<Job>, onCancel: (Long) -> Unit, onRetry: (Long) -> Unit, modifier: Modifier = Modifier) {
    val shown = jobs.takeLast(4)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 400f))
    ) {
        if (jobs.size > shown.size) {
            BasicText("+${jobs.size - shown.size} MORE IN LINE", style = mono(9.sp, Ox.Dim), modifier = Modifier.padding(4.dp))
        }
        shown.forEach { j ->
            key(j.id) {
                val vis = remember { MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(
                    visibleState = vis,
                    enter = slideInHorizontally(spring(dampingRatio = 0.62f, stiffness = 340f)) { it } + expandVertically() + fadeIn(),
                ) {
                    TapeRow(j, onCancel, onRetry)
                }
            }
        }
    }
}

@Composable
private fun TapeRow(j: Job, onCancel: (Long) -> Unit, onRetry: (Long) -> Unit) {
    val accent = Ox.of(j.kind)
    val target = when (j.state) {
        JobState.DONE -> 1f
        JobState.FAILED, JobState.CANCELED -> 0f
        else -> j.progress
    }
    val prog by animateFloatAsState(target, tween(380), label = "prog")
    val failed = j.state == JobState.FAILED
    val done = j.state == JobState.DONE
    val pct = (prog * 100).toInt().coerceIn(0, 100)

    Box(
        Modifier
            .padding(top = 6.dp)
            .fillMaxWidth()
            .height(if (failed) 74.dp else 54.dp)
            .background(if (failed) Ox.Flare.copy(alpha = 0.16f) else Ox.Ink2)
            .drawBehind {
                if (failed) {
                    var x = -size.height
                    while (x < size.width) {
                        drawLine(Ox.Flare.copy(alpha = 0.35f), Offset(x, size.height), Offset(x + size.height, 0f), 6f)
                        x += 26f
                    }
                }
                drawRect(accent, size = size.copy(width = size.width * prog))
            }
            .clickable(enabled = failed) { onRetry(j.id) }
            .clipToBounds()
    ) {
        // The row is drawn twice: once in bone, once in ink clipped to the progress fill,
        // so the text flips colour exactly where the bar passes under it.
        RowBody(j, pct, Ox.Bone, Ox.Dim, done, failed, Modifier)
        RowBody(
            j, pct, Ox.Ink, Ox.Ink.copy(alpha = 0.7f), done, failed,
            Modifier.drawWithContent { clipRect(right = size.width * prog) { this@drawWithContent.drawContent() } },
        )
        if (!done) {
            BasicText(
                if (failed) "✕" else "✕",
                style = mono(14.sp, Ox.Bone, w = 800),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .clickable { onCancel(j.id) }
                    .padding(horizontal = 14.dp, vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun RowBody(j: Job, pct: Int, fg: Color, sub: Color, done: Boolean, failed: Boolean, modifier: Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(start = 10.dp, end = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(62.dp)) {
            when {
                done -> BasicText("✓", style = display(24.sp, fg))
                failed -> BasicText("!!", style = display(22.sp, fg))
                else -> Odometer("%02d".format(pct.coerceAtMost(99)), display(22.sp, fg, w = 900))
            }
        }
        Column(Modifier.weight(1f)) {
            BasicText(
                j.title,
                style = mono(11.sp, fg, w = 700),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val line = when {
                failed -> (j.error ?: "failed") + " · TAP TO RETRY"
                done -> j.phase.uppercase()
                else -> buildString {
                    append(j.phase.uppercase())
                    if (j.item != null) append("  ·  ${j.item}")
                    if (j.speed != null && j.state == JobState.RUNNING) append("  ·  ${j.speed}")
                    if (j.eta > 0 && j.state == JobState.RUNNING) append("  ·  ${fmtDur(j.eta)} LEFT")
                }
            }
            // a failure gets room to say what went wrong in full
            BasicText(line, style = mono(if (failed) 9.sp else 8.sp, sub).copy(lineHeight = if (failed) 12.sp else androidx.compose.ui.unit.TextUnit.Unspecified), maxLines = if (failed) 3 else 1, overflow = TextOverflow.Ellipsis)
        }
        if (!failed) BasicText(j.label, style = mono(8.sp, sub, w = 700), modifier = Modifier.graphicsLayer { })
    }
}
