package app.munin.core.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme

/** How a [Panel] reads: plain, about data that left this device, or about something that went wrong. */
enum class PanelTone { PLAIN, LEFT, DANGER }

/**
 * A white sheet on the page, framed by a hairline, with no shadow. Munin's cards, notices and
 * grouped settings sit in one. Tappable when given [onClick].
 */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    tone: PanelTone = PanelTone.PLAIN,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MuninTheme.colors
    val (fill, frame) =
        when (tone) {
            PanelTone.PLAIN -> colors.surface to colors.line
            PanelTone.LEFT -> colors.leftWash to colors.leftMark
            PanelTone.DANGER -> colors.dangerWash to colors.danger
        }
    val body: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
    val shape = if (tone == PanelTone.PLAIN) MuninShape.panel else MuninShape.control
    // A washed tone is drawn over the surface, so it reads the same on the canvas in either theme.
    val background = Modifier.background(colors.surface, shape)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth().then(background),
            shape = shape,
            color = fill,
            contentColor = colors.ink,
            border = BorderStroke(1.dp, frame),
            content = body,
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth().then(background),
            shape = shape,
            color = fill,
            contentColor = colors.ink,
            border = BorderStroke(1.dp, frame),
            content = body,
        )
    }
}

/** A hairline rule between rows or sections, in place of a heavier card. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier, thickness = 1.dp, color = MuninTheme.colors.line)
}

/**
 * A section's title, in the display face. Marked as a heading, so a screen reader can jump between
 * sections.
 */
@Composable
fun SectionHeading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = MuninTheme.colors.ink,
    )
}

/** A short label on a recessed well, such as a reel's kind or a topic. */
@Composable
fun Tag(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier =
            modifier
                .background(MuninTheme.colors.well, MuninShape.tag)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MuninTheme.colors.inkSoft,
    )
}

/**
 * One tappable row in a list, ruled off from the next by a hairline below it. The row is a single
 * button to a screen reader, so the caller's merged description is what it hears.
 */
@Composable
fun ListRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val line = MuninTheme.colors.line
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .drawBehind {
                    val y = size.height - 0.5.dp.toPx()
                    drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }.padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}
