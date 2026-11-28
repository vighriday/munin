package app.munin.core.ui.component

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.munin.core.ui.theme.MuninTheme

/**
 * A screen's title bar: the title set in the display face on the page's own canvas, with no tint
 * or shadow when content scrolls beneath it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MuninTopBar(
    title: String,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = MuninTheme.colors
    TopAppBar(
        title = {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier,
        navigationIcon = navigationIcon,
        actions = actions,
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = colors.canvas,
                scrolledContainerColor = colors.canvas,
                navigationIconContentColor = colors.ink,
                titleContentColor = colors.ink,
                actionIconContentColor = colors.inkSoft,
            ),
    )
}
