package app.paisa.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Small, quiet chart pieces shared by the Dashboard and Wealth tabs. Colours come from the phone's theme. */

/** Secondary text: same colour as body text at lower emphasis. */
@Composable
internal fun muted(): Color = MaterialTheme.colorScheme.onSurfaceVariant

@Composable
internal fun SectionTitle(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
internal fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = muted(), modifier = Modifier.padding(vertical = 4.dp))

/** A rounded track with a filled part; past [max] the fill turns to the error colour. */
@Composable
internal fun Track(value: Long, max: Long, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, height: Int = 8) {
    val over = max in 1..<value
    val frac = if (max <= 0) 0f else (value.toFloat() / max).coerceIn(0f, 1f)
    Box(modifier.fillMaxWidth().height(height.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (frac > 0f) {
            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(CircleShape).background(if (over) MaterialTheme.colorScheme.error else color))
        }
    }
}

/** A label, a value on the right, and a bar under them scaled against [max]. */
@Composable
internal fun BarRow(
    label: String, value: String, amount: Long, max: Long, modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary, sub: Boolean = false, onClick: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = if (sub) 16.dp else 0.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, style = if (sub) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                color = if (sub) muted() else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(value, style = if (sub) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(4.dp))
        Track(amount, if (max <= 0) 1 else max, color = if (sub) color.copy(alpha = 0.5f) else color, height = if (sub) 4 else 6)
    }
}

/** One bar per month, oldest on the left; the [selected] one is in full colour, the rest faded. */
@Composable
internal fun MonthBars(labels: List<String>, values: List<Long>, selected: Int, onSelect: (Int) -> Unit) {
    val top = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
    val accent = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).clickable { onSelect(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                Canvas(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp)) {
                    val h = size.height * (v / top)
                    drawRoundRect(
                        color = if (i == selected) accent else accent.copy(alpha = 0.25f),
                        topLeft = Offset(0f, size.height - h),
                        size = Size(size.width, h.coerceAtLeast(2f)),
                        cornerRadius = CornerRadius(12f, 12f),
                    )
                }
                Text(
                    labels[i], style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
                    color = if (i == selected) MaterialTheme.colorScheme.onSurface else muted(),
                    fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** A single bar split into coloured parts, with a legend under it. */
@Composable
internal fun SplitBar(parts: List<Triple<String, Long, Color>>) {
    val shown = parts.filter { it.second > 0 }
    val total = shown.sumOf { it.second }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        shown.forEach { (_, v, c) -> Box(Modifier.weight(v.toFloat() / total).fillMaxHeight().background(c)) }
    }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { (label, v, c) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c))
                Text(label, style = MaterialTheme.typography.bodySmall, color = muted(), modifier = Modifier.padding(start = 8.dp).weight(1f))
                Text(rupeesRound(v), style = MaterialTheme.typography.bodySmall)
                Text("${v * 100 / total}%", style = MaterialTheme.typography.bodySmall, color = muted(), textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
            }
        }
    }
}

/** A coloured dot and short text, for a status that needs a glance, not a read. */
@Composable
internal fun Signal(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(start = 6.dp))
    }
}
