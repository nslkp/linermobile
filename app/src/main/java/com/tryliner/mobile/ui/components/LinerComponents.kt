package com.tryliner.mobile.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.tryliner.mobile.LinerApplication
import com.tryliner.mobile.ToastMessage
import com.tryliner.mobile.core.crypto.CoverSigner
import com.tryliner.mobile.core.model.Track
import com.tryliner.mobile.ui.icons.ExplicitBadge
import com.tryliner.mobile.ui.icons.LinerIcon
import com.tryliner.mobile.ui.icons.LinerVectorIcon
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme

enum class LinerButtonVariant { PRIMARY, SECONDARY, GLASS, GHOST, DANGER }

@Composable
fun LinerButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: LinerButtonVariant = LinerButtonVariant.PRIMARY,
    enabled: Boolean = true,
    cornerRadius: Dp = LinerRadii.Lg,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LinerTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(stiffness = 500f, dampingRatio = 0.75f),
        label = "btnScale",
    )

    val bg = when (variant) {
        LinerButtonVariant.PRIMARY -> colors.btnPrimaryBg
        LinerButtonVariant.SECONDARY -> colors.fill
        LinerButtonVariant.GLASS -> colors.bgGlass
        LinerButtonVariant.GHOST -> Color.Transparent
        LinerButtonVariant.DANGER -> colors.accentPrimary.copy(alpha = 0.16f)
    }.let { if (enabled) it else it.copy(alpha = it.alpha * 0.45f) }

    val borderCol = when (variant) {
        LinerButtonVariant.SECONDARY -> colors.borderAlpha14
        LinerButtonVariant.GLASS -> colors.borderAlpha14
        LinerButtonVariant.DANGER -> colors.accentPrimary.copy(alpha = 0.35f)
        else -> Color.Transparent
    }

    val shape = RoundedCornerShape(cornerRadius)
    Row(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(bg)
            .then(if (borderCol != Color.Transparent) Modifier.border(0.75.dp, borderCol, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun LinerIconButton(
    icon: LinerIcon,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LinerTheme.colors.textSecondary,
    containerColor: Color = Color.Transparent,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    activeDot: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, label = "iconScale")

    Box(
        modifier = modifier
            .size(size)
            .scale(scale)
            .clip(RoundedCornerShape(LinerRadii.Control))
            .background(containerColor)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LinerVectorIcon(icon = icon, tint = tint, size = iconSize)
        if (activeDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .size(3.5.dp)
                    .clip(CircleShape)
                    .background(tint),
            )
        }
    }
}

@Composable
fun LinerTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val shape = RoundedCornerShape(LinerRadii.Lg)
    val borderColor = if (isError) colors.accentPrimary else colors.borderAlpha14

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(colors.bgElevated)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leading != null) leading()
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                BasicText(
                    text = placeholder,
                    style = typo.label.copy(color = colors.textTertiary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = typo.label.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accentBrandText),
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun LinerToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinerTheme.colors
    val thumbBias by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(stiffness = 500f, dampingRatio = 0.78f),
        label = "toggleThumb",
    )
    val trackBg = if (checked) colors.accentBrand else colors.fillStrong
    val thumbColor = if (checked) colors.btnPrimaryText else colors.textPrimary

    Box(
        modifier = modifier
            .size(width = 44.dp, height = 24.dp)
            .clip(CircleShape)
            .background(trackBg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) }
            .padding(3.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.height * 0.5f
            val travel = size.width - size.height
            val cx = r + travel * thumbBias
            drawCircle(color = thumbColor, radius = r, center = Offset(cx, size.height * 0.5f))
        }
    }
}

/**
 * Custom Liner interactive slider with spring thickness expansion on touch/drag
 * (exact replica of `TimelineSlider` & `HorizontalVolumeControl`).
 */
@Composable
fun LinerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
    activeColor: Color = LinerTheme.colors.accentBrand,
    trackColor: Color = LinerTheme.colors.fillStrong,
    activeTrackColor: Color = LinerTheme.colors.borderAlpha33,
    baseHeight: Dp = 4.dp,
    expandedHeight: Dp = 7.dp,
) {
    var dragging by remember { mutableStateOf(false) }
    var widthPx by remember { mutableIntStateOf(1) }
    val heightDp by animateDpAsState(
        targetValue = if (dragging) expandedHeight else baseHeight,
        animationSpec = spring(stiffness = 400f, dampingRatio = 0.75f),
        label = "sliderH",
    )
    val clamped = value.coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)

    Box(
        modifier = modifier
            .height(28.dp)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    latestOnChange((offset.x / widthPx.toFloat()).coerceIn(0f, 1f))
                    latestOnFinished()
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        latestOnChange((offset.x / widthPx.toFloat()).coerceIn(0f, 1f))
                    },
                    onDragEnd = {
                        dragging = false
                        latestOnFinished()
                    },
                    onDragCancel = {
                        dragging = false
                        latestOnFinished()
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        latestOnChange((change.position.x / widthPx.toFloat()).coerceIn(0f, 1f))
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp),
        ) {
            val radius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
            drawRoundRect(
                color = if (dragging) activeTrackColor else trackColor,
                size = size,
                cornerRadius = radius,
            )
            val fillW = (size.width * clamped).coerceIn(0f, size.width)
            if (fillW > 0f) {
                drawRoundRect(
                    color = activeColor,
                    size = Size(fillW, size.height),
                    cornerRadius = radius,
                )
            }
        }
    }
}

@Composable
fun <T> LinerPillTabs(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val active = item == selected
            val bg = if (active) colors.btnPrimaryBg else colors.fill
            val fg = if (active) colors.btnPrimaryText else colors.textSecondary
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(bg)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(item) }
                    .padding(horizontal = 13.dp, vertical = 7.dp),
            ) {
                BasicText(
                    text = labelOf(item),
                    style = typo.body.copy(color = fg, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun CoverImage(
    url: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = LinerRadii.Control,
    coverSigner: CoverSigner? = null,
    circle: Boolean = false,
) {
    val colors = LinerTheme.colors
    var useFallback by remember(url) { mutableStateOf(false) }
    val effectiveUrl = remember(url, useFallback) {
        if (useFallback && coverSigner != null) {
            coverSigner.prepareFallback(url) ?: url
        } else {
            url
        }
    }
    val shape = if (circle) CircleShape else RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.bgElevated),
        contentAlignment = Alignment.Center,
    ) {
        if (!effectiveUrl.isNullOrBlank()) {
            val context = LocalContext.current
            val imageLoader = remember(context) {
                (context.applicationContext as? LinerApplication)?.imageLoader ?: ImageLoader(context)
            }
            AsyncImage(
                model = effectiveUrl,
                contentDescription = null,
                imageLoader = imageLoader,
                contentScale = ContentScale.Crop,
                onError = {
                    if (!useFallback && coverSigner != null) {
                        useFallback = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            LinerVectorIcon(icon = LinerIcon.LIBRARY, tint = colors.textTertiary, size = 18.dp)
        }
    }
}

@Composable
fun LinerSkeletonBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = LinerRadii.Control,
) {
    val colors = LinerTheme.colors
    val infinite = rememberInfiniteTransition(label = "skeleton")
    val sweep by infinite.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing)),
        label = "shimmerX",
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    colors = listOf(colors.borderAlpha14, colors.borderAlpha33, colors.borderAlpha14),
                    start = Offset(sweep * 400f, 0f),
                    end = Offset((sweep + 0.8f) * 400f, 200f),
                ),
            ),
    )
}

@Composable
fun SectionHeading(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = title,
            style = typo.heading.copy(color = colors.textPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) trailing()
    }
}

@Composable
fun TrackRow(
    track: Track,
    isPlaying: Boolean,
    isCurrent: Boolean,
    isLiked: Boolean,
    onClick: () -> Unit,
    onLikeClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    coverSigner: CoverSigner? = null,
    indexNumber: Int? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val rowBg = if (isCurrent) colors.fill else Color.Transparent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinerRadii.Item))
            .background(rowBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (indexNumber != null) {
            BasicText(
                text = indexNumber.toString(),
                style = typo.body.copy(
                    color = if (isCurrent) colors.accentBrandText else colors.textTertiary,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                ),
                modifier = Modifier.width(24.dp),
            )
        }
        Box(modifier = Modifier.size(46.dp)) {
            CoverImage(
                url = track.coverUrl,
                cornerRadius = LinerRadii.Control,
                coverSigner = coverSigner,
                modifier = Modifier.fillMaxSize(),
            )
            if (isCurrent && isPlaying) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(LinerRadii.Control))
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    LinerVectorIcon(icon = LinerIcon.ACTIVITY, tint = colors.accentBrand, size = 18.dp)
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            BasicText(
                text = track.title,
                style = typo.title.copy(
                    color = if (isCurrent) colors.accentBrandText else colors.textPrimary,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (track.explicit == true) {
                    ExplicitBadge(background = colors.fillStrong, contentColor = colors.textSecondary)
                }
                BasicText(
                    text = track.artistLine,
                    style = typo.body.copy(color = colors.textTertiary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (track.durationMs != null && track.durationMs > 0L) {
            BasicText(
                text = formatDurationMs(track.durationMs),
                style = typo.caption.copy(color = colors.textTertiary),
            )
        }
        if (onLikeClick != null && !track.isLocal) {
            LinerIconButton(
                icon = if (isLiked) LinerIcon.HEART_FILLED else LinerIcon.HEART_OUTLINE,
                tint = if (isLiked) colors.accentBrandText else colors.textTertiary,
                size = 32.dp,
                iconSize = 17.dp,
                onClick = onLikeClick,
            )
        }
        if (onMoreClick != null) {
            LinerIconButton(
                icon = LinerIcon.MORE,
                tint = colors.textTertiary,
                size = 32.dp,
                iconSize = 17.dp,
                onClick = onMoreClick,
            )
        }
    }
}

@Composable
fun MediaCard(
    title: String,
    subtitle: String,
    coverUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 148.dp,
    circleCover: Boolean = false,
    coverSigner: CoverSigner? = null,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    Column(
        modifier = modifier
            .width(width)
            .clip(RoundedCornerShape(LinerRadii.Item))
            .clickable(onClick = onClick)
            .padding(4.dp),
    ) {
        CoverImage(
            url = coverUrl,
            cornerRadius = LinerRadii.Item,
            circle = circleCover,
            coverSigner = coverSigner,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        )
        Spacer(Modifier.height(8.dp))
        BasicText(
            text = title,
            style = typo.label.copy(color = colors.textPrimary, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            BasicText(
                text = subtitle,
                style = typo.caption.copy(color = colors.textTertiary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun LinerDialog(
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(LinerRadii.Panel))
                    .background(colors.bgPanel)
                    .border(1.dp, colors.borderAlpha14, RoundedCornerShape(LinerRadii.Panel))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        text = title,
                        style = typo.heading.copy(color = colors.textPrimary),
                    )
                    LinerIconButton(
                        icon = LinerIcon.CLOSE,
                        onClick = onDismiss,
                        size = 30.dp,
                        iconSize = 16.dp,
                    )
                }
                Spacer(Modifier.height(14.dp))
                content()
            }
        }
    }
}

@Composable
fun LinerToastHost(
    toast: ToastMessage?,
    modifier: Modifier = Modifier,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    AnimatedVisibility(
        visible = toast != null,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier,
    ) {
        toast?.let { msg ->
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (msg.isError) colors.accentPrimary else colors.bgPanel)
                    .border(1.dp, colors.borderAlpha14, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    text = msg.text,
                    style = typo.body.copy(
                        color = if (msg.isError) Color.White else colors.textPrimary,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun MarqueeText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    BasicText(
        text = text,
        style = style,
        maxLines = 1,
        modifier = modifier.basicMarquee(),
    )
}

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatBytes(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L).toDouble()
    return when {
        b >= 1024 * 1024 * 1024 -> "%.2f GB".format(b / (1024 * 1024 * 1024))
        b >= 1024 * 1024 -> "%.1f MB".format(b / (1024 * 1024))
        b >= 1024 -> "%.0f KB".format(b / 1024)
        else -> "${bytes} B"
    }
}
