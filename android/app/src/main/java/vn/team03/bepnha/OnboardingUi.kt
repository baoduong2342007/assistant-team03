package vn.team03.bepnha

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Stage 1 of Hybrid Onboarding: a single concise intro screen shown once right after Welcome
 * (for both signed-in and Guest users), summarizing the 3 core capabilities, offering a quick
 * elder-friendly Simple Mode toggle, and always allowing Skip.
 */
@Composable fun OnboardingIntroScreen(
    simpleMode: Boolean,
    onToggleSimpleMode: (Boolean) -> Unit,
    onStartSpotlight: () -> Unit,
    onSkip: () -> Unit,
) {
    BackHandler(onBack = onSkip)
    Column(
        Modifier.fillMaxSize().background(KitchenGreen).testTag("onboarding-intro"),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(38.dp).background(Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    KitchenIcon(KitchenGlyph.BOWL, Modifier.size(20.dp), KitchenGreen)
                }
                Text(
                    "Bếp Nhà",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onSkip,
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                modifier = Modifier.heightIn(min = 48.dp).testTag("onboarding-intro-skip"),
            ) {
                Text("Bỏ qua", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }

        Column(
            Modifier.fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(KitchenSurface)
                .navigationBarsPadding(),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Nấu cơm nhà nhàn hơn mỗi ngày",
                        style = KitchenHeroTitle,
                        color = KitchenInk,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = "3 việc Bếp Nhà làm trọn gói giúp bạn:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = KitchenMuted,
                    )
                }

                IntroFeatureCard(
                    title = "1. Hỏi bếp soạn thực đơn",
                    body = "Nói bằng micro hoặc chọn đồ sẵn trong tủ lạnh, Bếp tự lên mâm cơm hợp khẩu vị và kiêng cữ.",
                    containerColor = Color(0xFFF3F8EE),
                    borderColor = Color(0xFFD4E5C7),
                    badgeBg = KitchenGreen,
                    badgeTint = KitchenGold,
                    titleColor = KitchenGreen,
                    glyph = KitchenGlyph.ASSISTANT,
                )
                IntroFeatureCard(
                    title = "2. Tự gom đồ Đi chợ",
                    body = "Chốt mâm cơm là có sẵn danh sách nguyên liệu theo đúng số người ăn, đi mua chỉ việc đánh dấu.",
                    containerColor = Color.White,
                    borderColor = KitchenCardBorder,
                    badgeBg = KitchenSoft,
                    badgeTint = KitchenGreen,
                    titleColor = KitchenInk,
                    vectorIcon = Icons.Outlined.ShoppingCart,
                )
                IntroFeatureCard(
                    title = "3. Nấu cùng tôi rảnh tay",
                    body = "Chữ to rõ ràng, hẹn giờ nhiều bếp và ra lệnh giọng nói khi tay đang bận nấu ăn.",
                    containerColor = Color(0xFFFDF3EA),
                    borderColor = Color(0xFFF0D8C6),
                    badgeBg = KitchenTerracotta,
                    badgeTint = Color.White,
                    titleColor = KitchenTerracotta,
                    glyph = KitchenGlyph.POT,
                )

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, KitchenCardBorder),
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .toggleable(
                            value = simpleMode,
                            role = Role.Switch,
                            onValueChange = onToggleSimpleMode,
                        )
                        .testTag("onboarding-intro-simple-mode"),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        KitchenIcon(KitchenGlyph.SLIDERS, Modifier.size(22.dp), KitchenGreen)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Bật chế độ tối giản", style = MaterialTheme.typography.titleSmall, color = KitchenInk)
                            Text(
                                "Giao diện gọn, dễ nhìn hơn cho người lớn tuổi (có thể đổi lại trong Cá nhân).",
                                style = MaterialTheme.typography.bodySmall,
                                color = KitchenMuted,
                            )
                        }
                        Switch(checked = simpleMode, onCheckedChange = null)
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth()
                    .background(KitchenSurface)
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onStartSpotlight,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = KitchenGreen, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("onboarding-intro-start"),
                ) {
                    Text("Chỉ tôi 3 nút chính", style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

@Composable private fun IntroFeatureCard(
    title: String,
    body: String,
    containerColor: Color,
    borderColor: Color,
    badgeBg: Color,
    badgeTint: Color,
    titleColor: Color,
    glyph: KitchenGlyph? = null,
    vectorIcon: ImageVector? = null,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                if (glyph != null) {
                    KitchenIcon(glyph, Modifier.size(20.dp), badgeTint)
                } else if (vectorIcon != null) {
                    Icon(vectorIcon, null, Modifier.size(20.dp), tint = badgeTint)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = titleColor)
                Text(body, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            }
        }
    }
}

/**
 * Stage 2 fixed instruction dock (bottom for Steps 1–2, top for Step 3) so instructions never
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
        SpotlightStep.ASK_MEAL -> "1. Nhờ Bếp soạn bữa ăn" to
            "Bạn có thể bấm thẳng nút đang phát sáng ở trên để thử ngay, hoặc bấm Tiếp theo để xem nút khác."
        SpotlightStep.COOK_ALONG -> "2. Nấu cùng tôi rảnh tay" to
            "Khi đứng bếp, bấm ô màu cam đang phát sáng để nghe đọc từng bước, hẹn giờ và nói lệnh rảnh tay."
        SpotlightStep.BOTTOM_NAV -> "3. Thực đơn, Đi chợ & Cá nhân" to
            "Chạm thanh dưới cùng để xem lịch tuần, danh sách đi chợ tự gom và cài Chế độ ăn & Dị ứng trong mục Cá nhân."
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
                        text = "Bước ${step.index + 1} / 3",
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

            val nextLabel = if (step == SpotlightStep.BOTTOM_NAV) "Xong, bắt đầu dùng" else "Tiếp theo"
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

/** Gentle dimming for non-target sections during Stage 2 (avoids scary full-black overlays). */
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

/**
 * Stage 3 reusable contextual tooltip anchored directly next to its real target control.
 * Never auto-dismisses so older users can read at their own pace.
 */
@Composable fun AnchoredFeatureHint(
    visible: Boolean,
    title: String,
    body: String,
    pointerLabel: String,
    pointerAtTop: Boolean,
    onDismiss: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    warmAccent: Boolean = false,
) {
    val motion = rememberMotionEnabled()
    val accent = if (warmAccent) KitchenTerracotta else KitchenGreen
    val container = if (warmAccent) Color(0xFFFDF2E9) else Color(0xFFEDF4E6)

    AnimatedVisibility(
        visible = visible,
        enter = if (motion) fadeIn(tween(180)) + expandVertically(tween(200)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(140)) + shrinkVertically(tween(160)) else ExitTransition.None,
        modifier = modifier,
        label = tag,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = container,
            border = BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth()
                .padding(contentPadding)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(tag),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pointerAtTop) {
                    Text(
                        text = pointerLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodySmall,
                        color = KitchenInk,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (!pointerAtTop) {
                        Text(
                            text = pointerLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Button(
                        onClick = onDismiss,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-dismiss"),
                    ) {
                        Text("Đã hiểu", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
