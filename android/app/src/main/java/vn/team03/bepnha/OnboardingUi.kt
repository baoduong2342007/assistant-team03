package vn.team03.bepnha

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * Fixed Spotlight instruction dock (bottom for Steps 1–3, top for Step 4) so instructions never
 * compute fragile coordinates or overlap highlighted targets at large font scales.
 */
@Composable fun SpotlightDock(
    step: SpotlightStep,
    atTop: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (title, body) = when (step) {
        SpotlightStep.SEARCH -> "1. Tìm món & nguyên liệu" to
            "Gõ tên món hoặc nguyên liệu đang có để tra nhanh công thức và món đã lưu."
        SpotlightStep.ASK_MEAL -> "2. Hỏi bếp" to
            "Chạm ô màu xanh để nhờ Bếp lên thực đơn, nói qua micro hoặc chọn đồ sẵn trong tủ lạnh."
        SpotlightStep.COOK_ALONG -> "3. Nấu cùng tôi" to
            "Chạm ô màu cam khi đứng bếp để nghe đọc từng bước, hẹn giờ và ra lệnh giọng nói."
        SpotlightStep.BOTTOM_NAV -> "4. Thực đơn, Đi chợ & Cá nhân" to
            "Xem lịch ăn, danh sách đi chợ tự gom và cài chế độ ăn, dị ứng trong Cá nhân."
    }
    val shape = if (atTop) {
        RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
    } else {
        RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    }
    val largeText = LocalDensity.current.fontScale > 1.3f
    val maxDockHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.45f).coerceAtLeast(220.dp)
    val dockScroll = remember(step) { ScrollState(0) }

    Surface(
        shape = shape,
        color = KitchenSurface,
        shadowElevation = 10.dp,
        border = BorderStroke(1.5.dp, KitchenGreen.copy(alpha = 0.28f)),
        modifier = modifier.fillMaxWidth().heightIn(max = maxDockHeight).testTag("spotlight-dock"),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(dockScroll)
                .then(if (atTop) Modifier.statusBarsPadding() else Modifier.navigationBarsPadding())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(shape = CircleShape, color = KitchenGreen) {
                    Text(
                        text = "Bước ${step.index + 1} / ${SpotlightStep.entries.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp).testTag("spotlight-step-label"),
                    )
                }
                TextButton(
                    onClick = onSkip,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("spotlight-skip"),
                ) {
                    Text("Bỏ qua", style = MaterialTheme.typography.labelLarge, color = KitchenMuted)
                }
            }

            Column(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = KitchenInk,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KitchenMuted,
                )
            }

            val nextLabel = if (step == SpotlightStep.BOTTOM_NAV) "Xong" else "Tiếp theo"
            if (step.index > 0 && !largeText) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onPrev,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, KitchenCardBorder),
                        modifier = Modifier.heightIn(min = 50.dp).testTag("spotlight-prev"),
                    ) {
                        Text("Trước", style = MaterialTheme.typography.labelLarge, color = KitchenGreen)
                    }
                    Button(
                        onClick = onNext,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = KitchenGreen, contentColor = Color.White),
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("spotlight-next"),
                    ) {
                        Text(nextLabel, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onNext,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = KitchenGreen, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("spotlight-next"),
                    ) {
                        Text(nextLabel, style = MaterialTheme.typography.titleSmall)
                    }
                    if (step.index > 0) {
                        OutlinedButton(
                            onClick = onPrev,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, KitchenCardBorder),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("spotlight-prev"),
                        ) {
                            Text("Quay lại bước trước", style = MaterialTheme.typography.labelLarge, color = KitchenGreen)
                        }
                    }
                }
            }
        }
    }
}

/** Gentle dimming for non-target sections during the Home Spotlight (avoids scary full-black overlays). */
fun Modifier.spotlightDim(dimmed: Boolean): Modifier =
    if (!dimmed) this
    else this.graphicsLayer { alpha = 0.36f }.inactiveContent(true)

/** Warm glowing highlight directly on a real target composable (draw-phase only, safe at all font scales). */
fun Modifier.spotlightTarget(
    active: Boolean,
    accentColor: Color = KitchenGreen,
    shape: Shape = KitchenCardShape,
): Modifier = if (!active) this else composed {
    val fullMotion = rememberMotionLevel() == MotionLevel.FULL
    val haloAlphaState = if (fullMotion) {
        val transition = rememberInfiniteTransition(label = "spotlight halo")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(900),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "spotlight halo alpha",
        )
    } else {
        null
    }
    this
        .drawWithContent {
            drawContent()
            val alpha = haloAlphaState?.value ?: 0.85f
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(
                outline = outline,
                color = KitchenGold.copy(alpha = alpha),
                style = Stroke(width = 5.dp.toPx()),
            )
        }
        .padding(5.dp)
        .border(BorderStroke(2.5.dp, accentColor), shape)
}

@Composable fun SpotlightBadge(text: String, color: Color = KitchenGreen, modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = color,
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

/** Minimalist lightbulb line icon matching Bếp Nhà's stroke language (zero external icon-font dependency). */
private val LightbulbVector: ImageVector by lazy {
    val ink = SolidColor(Color.Black)
    ImageVector.Builder(
        name = "LightbulbTip",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(stroke = ink, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(9f, 17f)
            lineTo(9f, 15.2f)
            curveTo(6.8f, 14f, 5.5f, 11.7f, 5.5f, 9.2f)
            curveTo(5.5f, 5.6f, 8.4f, 2.8f, 12f, 2.8f)
            curveTo(15.6f, 2.8f, 18.5f, 5.6f, 18.5f, 9.2f)
            curveTo(18.5f, 11.7f, 17.2f, 14f, 15f, 15.2f)
            lineTo(15f, 17f)
            close()
            moveTo(9.5f, 20f)
            lineTo(14.5f, 20f)
            moveTo(10.5f, 22f)
            lineTo(13.5f, 22f)
        }
    }.build()
}

/** Helper to bold specific key phrases inside concise tip bullets without raw markup clutter. */
fun tipLine(vararg parts: Pair<String, Boolean>): AnnotatedString = buildAnnotatedString {
    parts.forEach { (text, bold) ->
        if (bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = KitchenInk)) { append(text) }
        else append(text)
    }
}

/**
 * Contextual tooltip styled as a clean white elevated popover card with a subtle lightbulb icon,
 * scannable checkmark bullets, a small speech-bubble pointer, and a crisp outlined pill button.
 */
@Composable fun AnchoredFeatureHint(
    visible: Boolean,
    title: String,
    bullets: List<AnnotatedString>,
    onDismiss: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    pointerAtTop: Boolean = false,
) {
    val motion = rememberMotionEnabled()

    AnimatedVisibility(
        visible = visible,
        enter = if (motion) fadeIn(tween(180)) + expandVertically(tween(200)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(140)) + shrinkVertically(tween(160)) else ExitTransition.None,
        modifier = modifier,
        label = tag,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .padding(contentPadding)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(tag),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (pointerAtTop) {
                TipTriangle(pointingUp = true)
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.White,
                shadowElevation = 5.dp,
                border = BorderStroke(1.dp, KitchenCardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = LightbulbVector,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = KitchenMuted,
                        )
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = KitchenInk,
                        )
                    }
                    bullets.forEach { bullet ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                modifier = Modifier.padding(top = 2.dp).size(16.dp),
                                tint = KitchenMuted,
                            )
                            Text(
                                text = bullet,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KitchenMuted,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (!pointerAtTop) {
                TipTriangle(pointingUp = false)
            }

            Spacer(Modifier.height(6.dp))

            Surface(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp),
                color = Color.White,
                border = BorderStroke(1.dp, KitchenCardBorder),
                modifier = Modifier.heightIn(min = 44.dp).testTag("$tag-dismiss"),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = LightbulbVector,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = KitchenGreen,
                    )
                    Text(
                        text = "Đã hiểu",
                        style = MaterialTheme.typography.labelLarge,
                        color = KitchenInk,
                    )
                }
            }
        }
    }
}

@Composable private fun TipTriangle(pointingUp: Boolean) {
    Canvas(Modifier.width(16.dp).height(8.dp)) {
        val path = Path().apply {
            if (pointingUp) {
                moveTo(size.width / 2f, 0f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            } else {
                moveTo(0f, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width / 2f, size.height)
                close()
            }
        }
        drawPath(path, color = Color.White)
        drawPath(path, color = KitchenCardBorder, style = Stroke(width = 1.dp.toPx()))
    }
}
