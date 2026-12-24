package cc.tomko.outify.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import cc.tomko.outify.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CollapsingHeader(
    collapseFraction: Float,
    headerHeight: Dp,
    onBackPressed: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundContent: @Composable BoxScope.() -> Unit = {},
    titleContent: @Composable ColumnScope.() -> Unit,
    fabContent: @Composable (() -> Unit)? = null,
    actionButtonContent: @Composable (() -> Unit)? = null,
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val backgroundAlpha = collapseFraction
    val headerContentAlpha = 1f - (collapseFraction * 2).coerceAtMost(1f)

    val titleScale = lerp(1f, 0.75f, collapseFraction)
    val titlePaddingStart = lerp(24.dp, 72.dp, collapseFraction)
    val titleContainerHeight = lerp(88.dp, 56.dp, collapseFraction)
    val titleVerticalBias = lerp(1f, -1f, collapseFraction)
    val animatedTitleAlignment =
        BiasAlignment(horizontalBias = -1f, verticalBias = titleVerticalBias)

    val density = LocalDensity.current
    // Title must stop before however many action buttons the screen shows
    var actionsWidth by remember { mutableStateOf(0.dp) }
    val titlePaddingEnd = lerp(maxOf(120.dp, actionsWidth + 20.dp), actionsWidth + 20.dp, collapseFraction)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(headerHeight)
            .background(surfaceColor.copy(alpha = backgroundAlpha))
    ) {

        // Background layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = headerContentAlpha }
        ) {
            backgroundContent()
        }

        // Foreground
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {

            FilledIconButton(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 4.dp),
                onClick = onBackPressed
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.common_back)
                )
            }

            actionButtonContent?.let {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 12.dp, top = 4.dp)
                        .onSizeChanged { actionsWidth = with(density) { it.width.toDp() } }
                ) {
                    it()
                }
            }

            Box(
                modifier = Modifier
                    .align(animatedTitleAlignment)
                    // Expanded, a long title grows upwards instead of being cut off
                    .heightIn(min = titleContainerHeight)
                    .fillMaxWidth()
                    // A tall title reaches above the artwork's own fade, onto what may be a white cover
                    .background(
                        Brush.verticalGradient(
                            0f to surfaceColor.copy(alpha = 0f),
                            0.35f to surfaceColor.copy(alpha = 0.6f * headerContentAlpha),
                            1f to surfaceColor.copy(alpha = 0.6f * headerContentAlpha),
                        )
                    )
                    .padding(top = lerp(24.dp, 0.dp, collapseFraction))
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = titlePaddingStart, end = titlePaddingEnd)
                        .padding(bottom = lerp(12.dp, 0.dp, collapseFraction))
                        .layout { measurable, constraints ->
                            // Shrunk text still gets to use the whole visible width
                            val title = measurable.measure(
                                constraints.copy(
                                    minWidth = 0,
                                    maxWidth = (constraints.maxWidth / titleScale).toInt(),
                                )
                            )
                            val height = (title.height * titleScale).toInt()
                            layout((title.width * titleScale).toInt(), height) {
                                title.placeWithLayer(0, 0) {
                                    scaleX = titleScale
                                    scaleY = titleScale
                                    transformOrigin = TransformOrigin(0f, 0f)
                                }
                            }
                        }
                ) {
                    titleContent()
                }
            }

            fabContent?.let {
                val fabScale = 1f - collapseFraction

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp)
                        .graphicsLayer {
                            scaleX = fabScale
                            scaleY = fabScale
                            alpha = fabScale
                        }
                ) {
                    it()
                }
            }
        }
    }
}

/** Header title: up to three lines, smaller when it is long, one line once collapsed. */
@Composable
fun CollapsingHeaderTitle(text: String, collapseFraction: Float) {
    Text(
        text = text,
        // Relative, so lines close up when the text shrinks
        style = MaterialTheme.typography.headlineMedium.copy(lineHeight = 1.2.em),
        fontWeight = FontWeight.Bold,
        maxLines = if (collapseFraction > 0.5f) 1 else 3,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(
            minFontSize = MaterialTheme.typography.titleLarge.fontSize,
            maxFontSize = MaterialTheme.typography.headlineMedium.fontSize,
        ),
    )
}

class CollapsingHeaderState(
    val minHeightPx: Float,
    val maxHeightPx: Float,
    private val scope: CoroutineScope
) {

    val height = Animatable(maxHeightPx)

    val collapseFraction: Float
        get() = 1f - (
                (height.value - minHeightPx) /
                        (maxHeightPx - minHeightPx)
                ).coerceIn(0f, 1f)

    var canExpand: Boolean = false

    val nestedScrollConnection = object : NestedScrollConnection {

        override fun onPreScroll(
            available: Offset,
            source: NestedScrollSource
        ): Offset {
            val delta = available.y

            // Only expand when the list is scrolled all the way to the top
            if (delta > 0 && !canExpand) return Offset.Zero

            val previous = height.value

            val newHeight = (previous + delta)
                .coerceIn(minHeightPx, maxHeightPx)

            val consumed = newHeight - previous

            if (consumed != 0f) {
                scope.launch {
                    height.snapTo(newHeight)
                }
            }

            return Offset(0f, consumed)
        }
    }

    suspend fun snapIfNeeded(canExpand: Boolean) {
        val midpoint = (minHeightPx + maxHeightPx) / 2f
        val target =
            if (height.value > midpoint && canExpand)
                maxHeightPx
            else
                minHeightPx

        if (height.value != target) {
            height.animateTo(
                target,
                spring(stiffness = Spring.StiffnessMedium)
            )
        }
    }
}

@Composable
fun rememberCollapsingHeaderState(
    minHeight: Dp = 64.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
    maxHeight: Dp = 300.dp
): CollapsingHeaderState {

    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val minPx = with(density) { minHeight.toPx() }
    val maxPx = with(density) { maxHeight.toPx() }

    return remember(minPx, maxPx) {
        CollapsingHeaderState(minPx, maxPx, scope)
    }
}