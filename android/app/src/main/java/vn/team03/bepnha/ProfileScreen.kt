@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package vn.team03.bepnha

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import java.time.LocalTime

/**
 * Tab 4 — "Cá nhân" modeled after Xanh SM's airy, borderless layout:
 * 1) Borderless top avatar & account header directly on the warm cream canvas
 * 2) 2 featured Bento cards side-by-side ("Gia đình" & "Chế độ ăn & Dị ứng")
 * 3) 2×2 "Tác vụ" compact white action tiles
 * 4) Borderless flat "Cài đặt chung" list rows (including "Chế độ tối giản") + minimalist centered "Đăng xuất".
 */
@Composable fun ProfileHubScreen(vm: PlannerViewModel, actions: NativeActions) {
    val account = vm.state.account
    val profile = vm.state.profile
    val diet = vm.state.diet
    val fontScale = LocalDensity.current.fontScale
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }

    val dietSummary = remember(diet) {
        diet.describe().ifBlank { "Chưa thiết lập" }
    }
    LaunchedEffect(diet.isEmpty) {
        if (!diet.isEmpty) vm.dismissFeatureHint(FeatureHint.PROFILE_DIET)
    }
    val syncPillText = when {
        !account.isSignedIn -> "Đăng nhập để đồng bộ"
        vm.syncStatus is SyncStatus.Synced -> "Đã đồng bộ"
        vm.syncStatus is SyncStatus.Connecting || vm.syncStatus is SyncStatus.Pending -> "Đang đồng bộ…"
        vm.syncStatus is SyncStatus.Failed -> "Chưa đồng bộ được"
        else -> "Đã đăng nhập"
    }

    if (confirmSignOut) {
        SignOutConfirmDialog(
            vm = vm,
            actions = actions,
            confirmTag = "profile-sign-out-confirm",
            onDismiss = { confirmSignOut = false },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(KitchenPaper).testTag("profile-hub"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        // Tier 1: Single unified tappable borderless header for "Tài khoản & Đồng bộ"
        item("profile-header") {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { vm.navigate(Screen.ACCOUNT) }
                    .padding(vertical = 4.dp)
                    .testTag("profile-account-header"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.size(56.dp)) {
                        Box(
                            Modifier.fillMaxSize().clip(CircleShape).background(KitchenSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Person, null, Modifier.size(28.dp), tint = KitchenGreen)
                        }
                        if (account.isSignedIn) {
                            Box(
                                Modifier.align(Alignment.BottomEnd).size(18.dp)
                                    .clip(CircleShape).background(Color(0xFF2E7D32)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Outlined.Check, null, Modifier.size(12.dp), tint = Color.White)
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = account.displayName.ifBlank { profile.name },
                                style = MaterialTheme.typography.titleLarge,
                                color = KitchenInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = KitchenMuted)
                        }
                        Text(
                            text = if (account.isSignedIn) account.email else "Đang dùng thử (Khách)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = KitchenMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = Color.White,
                    border = BorderStroke(1.dp, KitchenCardBorder),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            if (account.isSignedIn) Icons.Outlined.CheckCircle else Icons.Outlined.AccountCircle,
                            null,
                            Modifier.size(15.dp),
                            tint = if (account.isSignedIn) KitchenGreen else KitchenTerracotta,
                        )
                        Text(syncPillText, style = MaterialTheme.typography.labelMedium, color = KitchenInk)
                    }
                }
            }
        }

        // Stage 3: Contextual first-time hint right above "Chế độ ăn & Dị ứng" when diet is not set yet
        if (vm.shouldShowHint(FeatureHint.PROFILE_DIET) && diet.isEmpty) {
            item("profile-diet-hint") {
                AnchoredFeatureHint(
                    visible = true,
                    title = "Cá nhân hóa cho gia đình",
                    bullets = listOf(
                        tipLine("Mở " to false, "Chế độ ăn & Dị ứng" to true, " để lọc món kiêng." to false),
                        tipLine("Bật " to false, "Chế độ tối giản" to true, " bên dưới nếu muốn chữ gọn hơn." to false),
                    ),
                    pointerAtTop = false,
                    onDismiss = { vm.dismissFeatureHint(FeatureHint.PROFILE_DIET) },
                    tag = "hint-profile-diet",
                )
            }
        }

        // Tier 2: 2 Featured Bento Cards ("Gia đình" & "Chế độ ăn & Dị ứng")
        item("profile-bento") {
            val familyCard: @Composable (Modifier) -> Unit = { mod ->
                ProfileBentoCard(
                    title = "Gia đình",
                    subtitle = "${profile.people} người · giờ ăn",
                    gradient = listOf(Color(0xFFF0F6EA), Color(0xFFFAFDF7)),
                    borderColor = Color(0xFFDCE9D2),
                    iconBg = KitchenSoft,
                    iconTint = KitchenGreen,
                    glyph = KitchenGlyph.PEOPLE,
                    testTag = "profile-bento-family",
                    modifier = mod,
                    onClick = { vm.navigate(Screen.FAMILY) },
                )
            }
            val dietCard: @Composable (Modifier) -> Unit = { mod ->
                ProfileBentoCard(
                    title = "Chế độ ăn & Dị ứng",
                    subtitle = dietSummary,
                    gradient = listOf(Color(0xFFFDF1E8), Color(0xFFFFFAF6)),
                    borderColor = Color(0xFFF0DCCB),
                    iconBg = KitchenPeach,
                    iconTint = KitchenTerracotta,
                    glyph = KitchenGlyph.BOWL,
                    testTag = "profile-bento-diet",
                    modifier = mod,
                    onClick = {
                        vm.dismissFeatureHint(FeatureHint.PROFILE_DIET)
                        vm.navigate(Screen.DIET)
                    },
                )
            }
            if (fontScale > 1.45f) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    familyCard(Modifier.fillMaxWidth())
                    dietCard(Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    familyCard(Modifier.weight(1f).fillMaxHeight())
                    dietCard(Modifier.weight(1f).fillMaxHeight())
                }
            }
        }

        // Tier 3: "Tác vụ" 2×2 white pill tiles
        item("profile-actions") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Tác vụ", style = MaterialTheme.typography.titleMedium, color = KitchenInk, modifier = Modifier.semantics { heading() })
                val rows = listOf(
                    listOf(
                        ProfileTileSpec("Món đã lưu", Icons.Outlined.FavoriteBorder, null, KitchenTerracotta, "profile-tile-favorites") { vm.navigate(Screen.FAVORITES) },
                        ProfileTileSpec("Trợ lý & Giọng nói", null, KitchenGlyph.MIC, KitchenGreen, "profile-tile-voice") { vm.navigate(Screen.VOICE) },
                    ),
                    listOf(
                        ProfileTileSpec("Thông báo & Nhắc nhở", Icons.Outlined.Notifications, null, Color(0xFFB57A1F), "profile-tile-reminders") { vm.navigate(Screen.REMINDERS) },
                        ProfileTileSpec("Đăng nhập và bảo mật", Icons.Outlined.Lock, null, KitchenGreen, "profile-row-security") { vm.navigate(Screen.SECURITY) },
                    ),
                )
                rows.forEach { pair ->
                    if (fontScale > 1.45f) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { spec -> ProfileActionTile(spec, Modifier.fillMaxWidth()) }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { spec -> ProfileActionTile(spec, Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        // Tier 4: Borderless flat "Cài đặt chung" list (zero enclosing card block!)
        item("profile-general-settings") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Cài đặt chung",
                    style = MaterialTheme.typography.titleMedium,
                    color = KitchenInk,
                    modifier = Modifier.padding(bottom = 6.dp).semantics { heading() },
                )
                // Elder-friendly Simple Mode toggle directly on the clean surface
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .toggleable(
                            value = vm.state.simpleMode,
                            role = Role.Switch,
                            onValueChange = { vm.setSimpleMode(it) },
                        )
                        .padding(vertical = 12.dp, horizontal = 4.dp)
                        .testTag("profile-simple-mode"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    KitchenIcon(KitchenGlyph.SLIDERS, Modifier.size(22.dp), KitchenMuted)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Chế độ tối giản", style = MaterialTheme.typography.bodyLarge, color = KitchenInk)
                        Text(
                            "Tối ưu chữ to và giao diện gọn cho người lớn tuổi",
                            style = MaterialTheme.typography.bodySmall,
                            color = KitchenMuted,
                        )
                    }
                    Switch(checked = vm.state.simpleMode, onCheckedChange = null)
                }
                BorderlessSettingsRow(
                    icon = Icons.Outlined.PlayArrow,
                    title = "Hướng dẫn sử dụng",
                    subtitle = "Xem lại 4 bước hướng dẫn và mẹo từng màn",
                    testTag = "profile-row-tutorial",
                    onClick = vm::replayTutorialFromProfile,
                )
                BorderlessSettingsRow(
                    icon = Icons.Outlined.Delete,
                    title = "Quản lý dữ liệu trên máy",
                    testTag = "profile-row-data",
                    onClick = { vm.navigate(Screen.DATA) },
                )
                BorderlessSettingsRow(
                    icon = Icons.Outlined.Info,
                    title = "Thông tin & Miễn trừ dinh dưỡng",
                    testTag = "profile-row-about",
                    onClick = { vm.navigate(Screen.ABOUT) },
                )
            }
        }

        // Minimalist flat footer
        item("profile-footer") {
            Column(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (account.isSignedIn) {
                    TextButton(
                        onClick = { confirmSignOut = true },
                        enabled = !vm.authSigningOut && !vm.authBusy && !vm.wipeInProgress && !vm.syncDeleting,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("profile-sign-out"),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ExitToApp, null, Modifier.size(20.dp), tint = KitchenInk)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (vm.authSigningOut) "Đang đăng xuất…" else "Đăng xuất",
                            style = MaterialTheme.typography.titleSmall,
                            color = KitchenInk,
                        )
                    }
                }
                Text(
                    "Bếp Nhà · v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = KitchenMuted,
                )
            }
        }
    }
}

private data class ProfileTileSpec(
    val title: String,
    val icon: ImageVector?,
    val glyph: KitchenGlyph?,
    val iconTint: Color,
    val testTag: String,
    val onClick: () -> Unit,
)

@Composable
private fun ProfileBentoCard(
    title: String,
    subtitle: String,
    gradient: List<Color>,
    borderColor: Color,
    iconBg: Color,
    iconTint: Color,
    glyph: KitchenGlyph,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.pressCompression(interaction).testTag(testTag),
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Brush.linearGradient(gradient))
                .padding(14.dp)
                .heightIn(min = 104.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = KitchenInk)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = KitchenMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.align(Alignment.BottomEnd).size(34.dp).clip(RoundedCornerShape(10.dp)).background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                KitchenIcon(glyph, Modifier.size(19.dp), tint = iconTint)
            }
        }
    }
}

@Composable
private fun ProfileActionTile(spec: ProfileTileSpec, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = spec.onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        border = BorderStroke(1.dp, KitchenCardBorder),
        modifier = modifier.heightIn(min = 54.dp).pressCompression(interaction).testTag(spec.testTag),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (spec.icon != null) Icon(spec.icon, null, Modifier.size(20.dp), tint = spec.iconTint)
            else if (spec.glyph != null) KitchenIcon(spec.glyph, Modifier.size(20.dp), tint = spec.iconTint)
            Text(
                spec.title,
                style = MaterialTheme.typography.labelLarge,
                color = KitchenInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BorderlessSettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = KitchenMuted)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = KitchenInk)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            }
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = KitchenMuted)
    }
}

// ---- Focused Sub-Screens under "Cá nhân" (Auto-Save everywhere except Diet) ------------------

@Composable fun AccountSettingsScreen(vm: PlannerViewModel, actions: NativeActions) {
    val account = vm.state.account
    val profile = vm.state.profile
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteCloud by rememberSaveable { mutableStateOf(false) }
    var showEmailAuth by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(account.isSignedIn) {
        if (account.isSignedIn && showEmailAuth) showEmailAuth = false
    }

    if (showEmailAuth && !account.isSignedIn) {
        val modalBusy = vm.authBusy || vm.passwordResetBusy
        Dialog(
            onDismissRequest = {
                if (!modalBusy) {
                    vm.clearAuthError()
                    vm.clearPasswordResetState()
                    showEmailAuth = false
                }
            },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !modalBusy, dismissOnClickOutside = false),
        ) {
            WelcomeAuth(
                vm = vm,
                actions = actions,
                fromWelcome = false,
                showGoogle = false,
                showGuest = false,
                onClose = {
                    vm.clearAuthError()
                    vm.clearPasswordResetState()
                    showEmailAuth = false
                },
            )
        }
    }

    if (confirmSignOut) {
        SignOutConfirmDialog(
            vm = vm,
            actions = actions,
            confirmTag = "account-sign-out-confirm",
            onDismiss = { confirmSignOut = false },
        )
    }

    if (confirmDeleteCloud) {
        AlertDialog(
            onDismissRequest = { confirmDeleteCloud = false },
            title = { Text("Xóa dữ liệu trên tài khoản?") },
            text = {
                Text(
                    "Bản đồng bộ của ${account.email} sẽ bị xóa vĩnh viễn khỏi máy chủ và không khôi phục được. Máy này sẽ đăng xuất; dữ liệu trên máy này vẫn giữ nguyên.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteCloud = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Hủy") }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteCloud = false
                        vm.deleteCloudData {
                            val token = vm.onGoogleSignOutStarted()
                            if (token != null) {
                                actions.signOutGoogle { vm.signOutAccount(token, clearLocalData = false) }
                            }
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("account-delete-cloud-confirm"),
                ) { Text("Xóa vĩnh viễn", color = DietConflictInk) }
            },
        )
    }

    val syncedCategories = remember {
        listOf(
            "Thực đơn 7 ngày",
            "Hồ sơ gia đình & dị ứng",
            "Món ăn đã lưu",
            "Danh sách đi chợ",
            "Lịch sử Hỏi bếp",
        )
    }
    val providerLabel = when {
        !account.isSignedIn -> "Đang dùng thử (Khách)"
        account.mode == AuthMode.EMAIL -> "Tài khoản Email"
        else -> "Tài khoản Google"
    }

    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper).testTag("account-settings-screen"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Tier 1: Borderless profile header
        item("account-header") {
            Column(
                Modifier.fillMaxWidth().testTag("account-card"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.size(64.dp)) {
                        Box(
                            Modifier.fillMaxSize().clip(CircleShape).background(KitchenSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Person, null, Modifier.size(32.dp), tint = KitchenGreen)
                        }
                        if (account.isSignedIn) {
                            Box(
                                Modifier.align(Alignment.BottomEnd).size(20.dp)
                                    .clip(CircleShape).background(Color(0xFF2E7D32)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Outlined.Check, null, Modifier.size(13.dp), tint = Color.White)
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            account.displayName.ifBlank { profile.name },
                            style = MaterialTheme.typography.titleLarge,
                            color = KitchenInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (account.isSignedIn) {
                            Text(
                                account.email,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KitchenMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("account-email"),
                            )
                        }
                        Surface(
                            color = if (account.isSignedIn) KitchenSoft else KitchenPeach,
                            shape = CircleShape,
                        ) {
                            Text(
                                providerLabel,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).testTag("account-status"),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (account.isSignedIn) KitchenGreen else KitchenTerracotta,
                            )
                        }
                    }
                }
                if (account.isSignedIn && account.needsEmailVerification) {
                    EmailVerificationBanner(vm, actions)
                }
            }
        }

        // Tier 2: Cloud Sync status + 5-category checklist + Sync Now (or Sign-In options for Guest)
        item("account-sync-card") {
            if (account.isSignedIn) {
                val isSyncing = vm.syncStatus is SyncStatus.Connecting || vm.syncStatus is SyncStatus.Pending
                KitchenCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Đồng bộ đám mây",
                            style = MaterialTheme.typography.titleMedium,
                            color = KitchenInk,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        Icon(
                            if (vm.syncStatus is SyncStatus.Failed) Icons.Outlined.Warning else Icons.Outlined.CheckCircle,
                            null,
                            Modifier.size(18.dp),
                            tint = if (vm.syncStatus is SyncStatus.Failed) DietConflictInk else KitchenGreen,
                        )
                    }
                    Text(
                        vm.syncStatusText ?: "Đã bật đồng bộ tự động trên tài khoản của bạn.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (vm.syncStatus is SyncStatus.Failed) DietConflictInk else KitchenGreen,
                        modifier = Modifier.testTag("account-sync-status"),
                    )
                    HorizontalDivider(color = KitchenLine)
                    Text("Dữ liệu đang được sao lưu tự động", style = MaterialTheme.typography.labelLarge, color = KitchenMuted)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        syncedCategories.forEach { itemLabel ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = KitchenGreen)
                                Text(itemLabel, style = MaterialTheme.typography.bodyMedium, color = KitchenInk)
                            }
                        }
                    }
                    KitchenOutlinedButton(
                        onClick = vm::syncNow,
                        enabled = !isSyncing && !vm.syncDeleting && !vm.wipeInProgress && !vm.authSigningOut,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("account-sync-now"),
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = KitchenGreen)
                            Spacer(Modifier.width(8.dp))
                            Text("Đang đồng bộ…")
                        } else {
                            Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Đồng bộ ngay")
                        }
                    }
                }
            } else {
                KitchenCard {
                    Text("Đăng nhập để đồng bộ", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(
                        "Đăng nhập bằng Google hoặc Email để sao lưu thực đơn, dị ứng, món đã lưu và lịch sử trò chuyện giữa nhiều máy. Dữ liệu hiện có trên máy vẫn được giữ nguyên.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = KitchenMuted,
                    )
                    KitchenButton(
                        onClick = {
                            val token = vm.onGoogleSignInStarted()
                            if (token != null) {
                                actions.signInWithGoogle { result -> vm.onGoogleSignInResult(result, fromWelcome = false, token = token) }
                            }
                        },
                        enabled = !vm.authBusy && !vm.wipeInProgress,
                        modifier = Modifier.fillMaxWidth().testTag("account-google-signin"),
                    ) {
                        if (vm.authBusy && !showEmailAuth) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(10.dp))
                            Text("Đang đăng nhập…", style = MaterialTheme.typography.bodyLarge)
                        } else {
                            Text("Đăng nhập bằng Google", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    KitchenOutlinedButton(
                        onClick = {
                            vm.clearAuthError()
                            vm.clearPasswordResetState()
                            showEmailAuth = true
                        },
                        enabled = !vm.authBusy && !vm.wipeInProgress && !vm.syncDeleting,
                        modifier = Modifier.fillMaxWidth().testTag("account-email-signin"),
                    ) {
                        Text("Đăng nhập / Đăng ký bằng Email", style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }

        // Tier 3: Borderless Account Management section
        if (account.isSignedIn) {
            item("account-management") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Quản lý tài khoản",
                        style = MaterialTheme.typography.titleMedium,
                        color = KitchenInk,
                        modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
                    )
                    if (vm.syncStatus != SyncStatus.Off || vm.syncDeleting) {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    enabled = !vm.syncDeleting && !vm.authSigningOut && !vm.authBusy && !vm.wipeInProgress,
                                    role = Role.Button,
                                ) { confirmDeleteCloud = true }
                                .padding(vertical = 14.dp, horizontal = 4.dp)
                                .testTag("account-delete-cloud"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(Icons.Outlined.Delete, null, Modifier.size(22.dp), tint = DietConflictInk)
                            Text(
                                if (vm.syncDeleting) "Đang xóa dữ liệu trên đám mây…" else "Xóa dữ liệu đồng bộ trên đám mây",
                                style = MaterialTheme.typography.bodyLarge,
                                color = DietConflictInk,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = KitchenMuted)
                        }
                        HorizontalDivider(color = KitchenLine)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(
                                enabled = !vm.authSigningOut && !vm.authBusy && !vm.wipeInProgress && !vm.syncDeleting,
                                role = Role.Button,
                            ) { confirmSignOut = true }
                            .padding(vertical = 14.dp, horizontal = 4.dp)
                            .testTag("account-sign-out"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ExitToApp, null, Modifier.size(22.dp), tint = KitchenInk)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (vm.authSigningOut) "Đang đăng xuất…" else "Đăng xuất",
                                style = MaterialTheme.typography.bodyLarge,
                                color = KitchenInk,
                            )
                            Text(
                                "Dọn dữ liệu tạm trên máy để sẵn sàng đổi tài khoản.",
                                style = MaterialTheme.typography.bodySmall,
                                color = KitchenMuted,
                            )
                        }
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = KitchenMuted)
                    }
                }
            }
        }
    }
}

@Composable fun FamilyInfoScreen(vm: PlannerViewModel, actions: NativeActions) {
    val profile = vm.state.profile
    val focus = LocalFocusManager.current
    var name by rememberSaveable { mutableStateOf(profile.name) }
    var nameFocused by remember { mutableStateOf(false) }

    fun draftName(): String = name.trim().take(35).ifBlank { vm.state.profile.name }

    // Keep text field synced with remote/fallback updates only while unfocused so Vietnamese IME typing never resets.
    LaunchedEffect(profile.name, nameFocused) {
        if (!nameFocused && name != profile.name) name = profile.name
    }

    // Auto-save family name softly after the user pauses typing; read latest vm.state.profile to never overwrite concurrent +/- or time edits.
    LaunchedEffect(name) {
        if (name.isBlank()) return@LaunchedEffect
        val clean = name.trim().take(35)
        if (clean == vm.state.profile.name) return@LaunchedEffect
        delay(650L)
        val latest = vm.state.profile
        vm.saveFamily(clean, latest.people, latest.breakfast, latest.lunch, latest.dinner, silent = true)
    }

    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper).imePadding().testTag("family-info-screen"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                "Thay đổi được tự động lưu và cập nhật ngay vào định lượng nấu ăn.",
                style = MaterialTheme.typography.bodySmall,
                color = KitchenMuted,
            )
        }
        item {
            KitchenCard {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(35) },
                    label = { Text("Tên gia đình") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth()
                        .onFocusChanged { state ->
                            val lostFocus = nameFocused && !state.isFocused
                            nameFocused = state.isFocused
                            if (lostFocus) {
                                val latest = vm.state.profile
                                vm.saveFamily(draftName(), latest.people, latest.breakfast, latest.lunch, latest.dinner, silent = true)
                            }
                        }
                        .testTag("family-name"),
                )
                HorizontalDivider(color = KitchenLine)
                Text("Nhà mình có mấy người ăn?", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${profile.people} người",
                    style = MaterialTheme.typography.titleLarge,
                    color = KitchenGreen,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().testTag("family-people"),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    KitchenOutlinedButton(
                        onClick = {
                            val latest = vm.state.profile
                            if (latest.people > 1) vm.saveFamily(draftName(), latest.people - 1, latest.breakfast, latest.lunch, latest.dinner, silent = true)
                        },
                        enabled = profile.people > 1,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp).semantics { contentDescription = "Giảm số người ăn" },
                    ) { Text("−", fontSize = 24.sp) }
                    KitchenOutlinedButton(
                        onClick = {
                            val latest = vm.state.profile
                            if (latest.people < 12) vm.saveFamily(draftName(), latest.people + 1, latest.breakfast, latest.lunch, latest.dinner, silent = true)
                        },
                        enabled = profile.people < 12,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp).semantics { contentDescription = "Tăng số người ăn" },
                    ) { Text("+", fontSize = 24.sp) }
                }
            }
        }
        item {
            KitchenCard {
                Text("Giờ dùng bữa mặc định", style = MaterialTheme.typography.titleMedium)
                TimePickRow("Bữa sáng", profile.breakfast, actions) { picked ->
                    val latest = vm.state.profile
                    vm.saveFamily(draftName(), latest.people, picked, latest.lunch, latest.dinner, silent = true)
                }
                HorizontalDivider(color = KitchenLine)
                TimePickRow("Bữa trưa", profile.lunch, actions) { picked ->
                    val latest = vm.state.profile
                    vm.saveFamily(draftName(), latest.people, latest.breakfast, picked, latest.dinner, silent = true)
                }
                HorizontalDivider(color = KitchenLine)
                TimePickRow("Bữa tối", profile.dinner, actions) { picked ->
                    val latest = vm.state.profile
                    vm.saveFamily(draftName(), latest.people, latest.breakfast, latest.lunch, picked, silent = true)
                }
            }
        }
    }
}

@Composable
private fun TimePickRow(
    label: String,
    time: LocalTime,
    actions: NativeActions,
    onPicked: (LocalTime) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = KitchenInk, modifier = Modifier.weight(1f))
        OutlinedButton(
            onClick = { actions.pickTime(time, onPicked) },
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, KitchenCardBorder),
        ) {
            Text(time.toString(), style = MaterialTheme.typography.titleMedium, color = KitchenGreen)
        }
    }
}

@Composable fun DietSettingsScreen(vm: PlannerViewModel) {
    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper).imePadding().testTag("diet-settings-screen"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { DietCard(vm) }
    }
}

@Composable fun VoiceSettingsScreen(vm: PlannerViewModel) {
    val saved = vm.state.voice
    val focus = LocalFocusManager.current
    var address by rememberSaveable { mutableStateOf(saved.addressAs) }
    var addressFocused by remember { mutableStateOf(false) }

    fun draftAddress(): String = if (address.isBlank()) vm.state.voice.addressAs else VoiceSettings.clean(address)

    LaunchedEffect(saved.addressAs, addressFocused) {
        if (!addressFocused && address != saved.addressAs) address = saved.addressAs
    }

    LaunchedEffect(address) {
        if (address.isBlank()) return@LaunchedEffect
        val clean = VoiceSettings.clean(address)
        if (clean == vm.state.voice.addressAs) return@LaunchedEffect
        delay(650L)
        val latest = vm.state.voice
        vm.saveVoiceSettings(clean, latest.readAloud, latest.rate, latest.liveVoice, silent = true)
    }

    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper).imePadding().testTag("voice-settings-screen"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text("Mọi tùy chỉnh giọng nói đều được tự động lưu ngay.", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
        }
        item {
            KitchenCard {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it.take(20) },
                    label = { Text("Trợ lý gọi bạn là") },
                    placeholder = { Text("Ví dụ: bác, cô, bà, bạn") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth()
                        .onFocusChanged { state ->
                            val lostFocus = addressFocused && !state.isFocused
                            addressFocused = state.isFocused
                            if (lostFocus) {
                                val latest = vm.state.voice
                                vm.saveVoiceSettings(draftAddress(), latest.readAloud, latest.rate, latest.liveVoice, silent = true)
                            }
                        }
                        .testTag("voice-address"),
                )
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .toggleable(value = saved.readAloud, role = Role.Switch) {
                            val latest = vm.state.voice
                            vm.saveVoiceSettings(draftAddress(), it, latest.rate, latest.liveVoice, silent = true)
                        }
                        .testTag("voice-read-aloud"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Đọc to câu trả lời", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Switch(checked = saved.readAloud, onCheckedChange = null)
                }
                Text("Tốc độ đọc", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoiceSettings.RATES.forEach { (value, label) ->
                        val selected = saved.rate == value
                        val mod = Modifier.weight(1f).heightIn(min = 48.dp).semantics { this.selected = selected }
                        if (selected) KitchenButton(onClick = { val latest = vm.state.voice; vm.saveVoiceSettings(draftAddress(), latest.readAloud, value, latest.liveVoice, silent = true) }, modifier = mod) { Text(label) }
                        else KitchenOutlinedButton(onClick = { val latest = vm.state.voice; vm.saveVoiceSettings(draftAddress(), latest.readAloud, value, latest.liveVoice, silent = true) }, modifier = mod) { Text(label) }
                    }
                }
                KitchenOutlinedButton(
                    onClick = { vm.previewVoice(draftAddress(), saved.rate) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("voice-preview"),
                ) { Text("Nghe thử giọng đọc") }
                if (vm.assistantConfigured) {
                    HorizontalDivider(color = KitchenLine)
                    Text("Giọng Gemini khi “Nấu cùng tôi”", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                    VoiceSettings.LIVE_VOICES.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (value, label) ->
                                val selected = saved.liveVoice == value
                                val mod = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live-voice-$value").semantics { this.selected = selected }
                                if (selected) KitchenButton(onClick = { val latest = vm.state.voice; vm.saveVoiceSettings(draftAddress(), latest.readAloud, latest.rate, value, silent = true) }, modifier = mod) { Text(label) }
                                else KitchenOutlinedButton(onClick = { val latest = vm.state.voice; vm.saveVoiceSettings(draftAddress(), latest.readAloud, latest.rate, value, silent = true) }, modifier = mod) { Text(label) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Unified "Thông báo & Nhắc nhở" merging meal cooking reminders, morning shopping reminder, and permissions (auto-save). */
@Composable fun ReminderSettingsScreen(vm: PlannerViewModel, actions: NativeActions) {
    val shopping = vm.state.shopping
    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper).testTag("reminders-screen"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item("meal-reminders") {
            KitchenCard {
                Text("Nhắc vào bếp hôm nay", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text("Bật nhắc khi đến giờ chuẩn bị. Thay đổi tự động lưu.", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                Meal.entries.forEachIndexed { idx, meal ->
                    if (idx > 0) HorizontalDivider(color = KitchenLine)
                    val mealKey = PlannerEngine.key(vm.today, meal)
                    val enabled = mealKey in vm.state.reminders
                    val time = vm.state.profile.time(meal)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(meal.title, style = MaterialTheme.typography.titleSmall, color = KitchenInk)
                            Text("Giờ ăn: $time", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                        }
                        TextButton(onClick = {
                            actions.pickTime(time) { picked ->
                                val latestEnabled = PlannerEngine.key(vm.today, meal) in vm.state.reminders
                                vm.saveReminder(picked, latestEnabled, meal = meal, date = vm.today, silent = true)
                            }
                        }) { Text("Đổi giờ") }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { on ->
                                vm.saveReminder(time, on, meal = meal, date = vm.today, silent = false)
                                if (on && !vm.notifications) actions.notifications()
                            },
                            modifier = Modifier.testTag("reminder-toggle-${meal.value}"),
                        )
                    }
                }
                if (vm.tasks.isNotEmpty()) {
                    KitchenOutlinedButton(
                        onClick = { actions.calendar(vm.tasks) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("Thêm lịch nấu hôm nay vào Lịch điện thoại") }
                }
            }
        }
        item("shopping-reminder") {
            KitchenCard {
                Text("Nhắc đi chợ mỗi sáng", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .toggleable(value = shopping.enabled, role = Role.Switch) { on ->
                            vm.saveShoppingReminder(on, shopping.time, silent = true)
                            if (on && !vm.notifications) actions.notifications()
                        }
                        .testTag("shopping-enabled"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Nhắc đồ còn thiếu mỗi sáng", style = MaterialTheme.typography.titleSmall)
                        Text("Chỉ nhắc khi thực đơn hôm đó còn đồ chưa mua.", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                    }
                    Switch(checked = shopping.enabled, onCheckedChange = null)
                }
                TimePickRow("Giờ nhắc đi chợ", shopping.time, actions) { picked ->
                    vm.saveShoppingReminder(vm.state.shopping.enabled, picked, silent = true)
                }
            }
        }
        item("permissions") { PermissionInfo(vm, actions) }
    }
}

@Composable fun SecuritySettingsScreen(vm: PlannerViewModel, actions: NativeActions) {
    val security = vm.state.security
    var authenticating by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper).testTag("security-settings-screen"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            KitchenCard {
                Text("Bảo mật & Quyền riêng tư", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    "Hồ sơ gia đình, dị ứng và lịch sử trò chuyện được mã hóa trên máy bằng Android Keystore.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KitchenMuted,
                )
                AutoSecurityToggle(
                    title = "Trợ lý AI trực tuyến",
                    subtitle = if (security.cloudAiEnabled) "Gửi câu hỏi và ngữ cảnh bữa ăn đến máy chủ khi dùng AI."
                    else "Chỉ dùng công thức và trợ lý có sẵn trên máy.",
                    checked = security.cloudAiEnabled,
                    testTag = "security-cloud-ai",
                ) { vm.saveSecuritySettings(security.copy(cloudAiEnabled = it)) }
                if (security.cloudAiEnabled) {
                    AutoSecurityToggle(
                        title = "Tự động ẩn thông tin cá nhân khi hỏi AI",
                        subtitle = "Che số điện thoại và email trước khi gửi câu hỏi.",
                        checked = security.piiRedactionEnabled,
                        testTag = "security-pii-redaction",
                    ) { vm.saveSecuritySettings(security.copy(piiRedactionEnabled = it)) }
                }
                AutoSecurityToggle(
                    title = "Khóa ứng dụng khi mở lại",
                    subtitle = "Dùng vân tay, khuôn mặt hoặc mã khóa máy để mở Bếp Nhà.",
                    checked = security.appLockEnabled,
                    enabled = !authenticating,
                    testTag = "security-app-lock",
                ) { enabled ->
                    if (enabled && !actions.canUseAppLock()) {
                        vm.showMessage("Hãy thiết lập khóa màn hình trong Cài đặt của điện thoại rồi thử lại.")
                    } else if (!authenticating) {
                        authenticating = true
                        actions.authenticate(
                            "Xác thực khóa ứng dụng",
                            if (enabled) "Xác thực để bật khóa ứng dụng." else "Xác thực để tắt khóa ứng dụng.",
                            {
                                authenticating = false
                                vm.saveSecuritySettings(vm.state.security.copy(appLockEnabled = enabled))
                            },
                            { error ->
                                authenticating = false
                                vm.showMessage(error)
                            },
                        )
                    }
                }
                AutoSecurityToggle(
                    title = "Ẩn nội dung khi chuyển ứng dụng",
                    subtitle = "Ẩn bản xem trước của Bếp Nhà và chặn chụp ảnh màn hình.",
                    checked = security.screenProtectionEnabled,
                    testTag = "security-screen-protect",
                ) { vm.saveSecuritySettings(security.copy(screenProtectionEnabled = it)) }
            }
        }
    }
}

@Composable
private fun AutoSecurityToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = KitchenInk)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable fun DataManagementScreen(vm: PlannerViewModel, actions: NativeActions) {
    var confirmClearChat by rememberSaveable { mutableStateOf(false) }
    var wipeStep by rememberSaveable { mutableIntStateOf(0) }

    if (confirmClearChat) {
        AlertDialog(
            onDismissRequest = { confirmClearChat = false },
            title = { Text("Xóa lịch sử trò chuyện?") },
            text = {
                Text(
                    if (vm.state.account.isSignedIn) "Các tin nhắn sẽ bị xóa khỏi máy này và mọi máy đăng nhập ${vm.state.account.email}."
                    else "Các tin nhắn sẽ bị xóa khỏi máy.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            dismissButton = { TextButton(onClick = { confirmClearChat = false }) { Text("Hủy") } },
            confirmButton = {
                TextButton(onClick = { confirmClearChat = false; vm.clearAssistantHistory() }) { Text("Xóa", color = DietConflictInk) }
            },
        )
    }

    if (wipeStep > 0) {
        val finalStep = wipeStep == 2
        AlertDialog(
            onDismissRequest = { wipeStep = 0 },
            title = { Text("Bước $wipeStep/2 · ${if (finalStep) "Xác nhận xóa hẳn" else "Xóa dữ liệu trên máy"}") },
            text = {
                Text(
                    if (finalStep) "Toàn bộ dữ liệu của Bếp Nhà trên máy này sẽ bị xóa vĩnh viễn. Bạn có chắc muốn xóa?"
                    else "Thao tác này sẽ xóa hồ sơ gia đình, dị ứng, lịch sử trò chuyện, nhắc nhở và món đã lưu trên máy này." +
                        if (vm.state.account.isSignedIn) " Bản đồng bộ trên tài khoản ${vm.state.account.email} vẫn được giữ." else "",
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            dismissButton = { TextButton(onClick = { wipeStep = 0 }) { Text("Hủy") } },
            confirmButton = {
                TextButton(onClick = {
                    if (finalStep) { wipeStep = 0; vm.wipeAllLocalData() } else wipeStep = 2
                }) {
                    if (finalStep) Text("Xóa hẳn", color = DietConflictInk) else Text("Tiếp tục")
                }
            },
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper).testTag("data-management-screen"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            KitchenCard {
                Text("Dữ liệu trên máy", style = MaterialTheme.typography.titleMedium)
                Text("Món đã lưu được quản lý riêng trong mục Tác vụ của Cá nhân.", style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
                KitchenOutlinedButton(
                    onClick = { confirmClearChat = true },
                    enabled = !vm.wipeInProgress && !vm.syncDeleting && !vm.assistantBusy && vm.assistantProposal == null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Xóa lịch sử trò chuyện")
                }
                OutlinedButton(
                    onClick = { wipeStep = 1 },
                    enabled = !vm.wipeInProgress && !vm.syncDeleting && !vm.authSigningOut,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("security-wipe-all"),
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, DietConflictInk),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DietConflictInk),
                ) {
                    Text(if (vm.wipeInProgress) "Đang xóa dữ liệu…" else "Xóa toàn bộ dữ liệu trên máy", textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable fun AboutNutritionScreen(vm: PlannerViewModel) {
    LazyColumn(
        Modifier.fillMaxSize().background(KitchenPaper).testTag("about-screen"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            KitchenCard {
                KitchenBrand()
                Text("Phiên bản ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = KitchenMuted)
                Text(
                    "Kho công thức tích hợp sẵn ${vm.engine.recipes.size} món ăn gia đình Việt, dùng được ngay cả khi không có mạng.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KitchenInk,
                )
                HorizontalDivider(color = KitchenLine)
                Text("Miễn trừ trách nhiệm dinh dưỡng", style = MaterialTheme.typography.titleSmall, color = KitchenGreen)
                Text(
                    "Dữ liệu dinh dưỡng (bản ${vm.engine.nutrition.datasetVersion}) và các cảnh báo dị ứng chỉ mang tính tham khảo hỗ trợ bữa cơm hàng ngày, không thay thế tư vấn của bác sĩ hoặc chuyên gia dinh dưỡng. Luôn kiểm tra nhãn thành phần thực tế của gia vị và nguyên liệu trước khi nấu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KitchenMuted,
                )
            }
        }
    }
}
