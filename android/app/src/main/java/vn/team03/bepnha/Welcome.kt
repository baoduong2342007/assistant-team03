package vn.team03.bepnha

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private val FieldBackground = Color(0xFFF4F1EA)

/** First run only: sign in with email or Google, or continue as guest, then a one-card family setup. */
@Composable fun WelcomeFlow(vm: PlannerViewModel, actions: NativeActions) {
    var setup by rememberSaveable { mutableStateOf(vm.pendingWelcomeAccount != null) }
    LaunchedEffect(vm.pendingWelcomeAccount) {
        if (vm.pendingWelcomeAccount != null) setup = true
    }
    val cancelSignIn: () -> Unit = {
        setup = false
        if (vm.state.account.isSignedIn || vm.pendingWelcomeAccount != null) {
            val token = vm.onGoogleSignOutStarted()
            if (token != null) {
                vm.stopSync()
                actions.signOutGoogle { vm.cancelWelcomeSignIn(token) }
            }
        } else {
            vm.cancelWelcomeSignIn()
        }
    }
    BackHandler(enabled = setup && !vm.authBusy, onBack = cancelSignIn)
    Box(Modifier.fillMaxSize().background(KitchenGreen).testTag("welcome")) {
        Image(painterResource(R.drawable.family_meal), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        AnimatedContent(setup, label = "welcome step", transitionSpec = {
            (fadeIn(tween(ComponentMotionMillis)) + slideInVertically(tween(ComponentMotionMillis)) { it / 8 }) togetherWith
                fadeOut(tween(ComponentMotionMillis))
        }) { setupStep ->
            if (setupStep) {
                WelcomeSetup(
                    vm = vm,
                    account = vm.pendingWelcomeAccount ?: vm.state.account.takeIf { it.isSignedIn },
                    onBack = cancelSignIn,
                )
            } else {
                WelcomeAuth(
                    vm = vm,
                    actions = actions,
                    onGoogle = {
                        val token = vm.onGoogleSignInStarted()
                        if (token != null) {
                            actions.signInWithGoogle { result -> vm.onGoogleSignInResult(result, fromWelcome = true, token = token) }
                            true
                        } else {
                            false
                        }
                    },
                    onGuest = {
                        if (vm.state.account.isSignedIn || vm.pendingWelcomeAccount != null) {
                            val token = vm.onGoogleSignOutStarted()
                            if (token != null) {
                                vm.stopSync()
                                actions.signOutGoogle { vm.continueAsGuest(token) }
                            }
                        } else {
                            vm.continueAsGuest()
                        }
                    },
                )
            }
        }
    }
}

@Composable private fun WelcomeLogo(size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
        KitchenIcon(KitchenGlyph.BOWL, Modifier.size(size * 0.5f), KitchenGreen)
    }
}

@Composable private fun WelcomeSetup(vm: PlannerViewModel, account: AccountProfile?, onBack: () -> Unit) {
    var name by rememberSaveable(account?.uid) { mutableStateOf(account?.suggestedFamilyName.orEmpty()) }
    var people by rememberSaveable { mutableIntStateOf(vm.state.profile.people) }
    Column(Modifier.fillMaxSize()) {
        // The photo stays visible above the card, tinted like the reference's header.
        Box(Modifier.fillMaxWidth().weight(0.32f).background(KitchenGreen.copy(alpha = 0.6f)).statusBarsPadding()) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).testTag("welcome-back"),
                colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.28f), contentColor = Color.White),
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", Modifier.size(20.dp))
            }
            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WelcomeLogo(40.dp)
                Text("Bếp Nhà", style = MaterialTheme.typography.headlineSmall, color = Color.White)
            }
        }
        Column(Modifier.fillMaxWidth().weight(0.68f).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Color.White)
            .verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding().padding(24.dp).testTag("welcome-setup"),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Chào mừng bạn!", style = KitchenHeroTitle, color = KitchenInk, modifier = Modifier.semantics { heading() })
                if (account != null && account.isSignedIn) {
                    Text(
                        "Đã đăng nhập: ${account.email}",
                        style = MaterialTheme.typography.labelLarge,
                        color = KitchenGreen,
                        modifier = Modifier.testTag("welcome-signed-in-email"),
                    )
                }
                Text("Cho Bếp Nhà biết một chút về gia đình để tính đúng định lượng và khẩu phần.",
                    style = MaterialTheme.typography.bodyMedium, color = KitchenMuted)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Tên gia đình", style = MaterialTheme.typography.labelLarge, color = KitchenInk)
                TextField(name, { name = it.take(35) }, Modifier.fillMaxWidth().testTag("welcome-name"), singleLine = true,
                    placeholder = { Text("Ví dụ: Nhà mình, Nhà bà Lan") }, shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    colors = TextFieldDefaults.colors(unfocusedContainerColor = FieldBackground, focusedContainerColor = FieldBackground,
                        unfocusedIndicatorColor = Color.Transparent, focusedIndicatorColor = Color.Transparent))
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Số người ăn", style = MaterialTheme.typography.labelLarge, color = KitchenInk)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FieldBackground).padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    StepButton("−", "Bớt một người", people > 1) { people-- }
                    Text("$people người", Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }.testTag("welcome-people"),
                        style = MaterialTheme.typography.titleMedium, color = KitchenInk, textAlign = TextAlign.Center)
                    StepButton("+", "Thêm một người", people < 12) { people++ }
                }
            }
            Text("Giờ ăn, khẩu vị và dị ứng có thể chỉnh sau trong mục Gia đình.",
                style = MaterialTheme.typography.bodySmall, color = KitchenMuted)
            Spacer(Modifier.weight(1f, fill = false).heightIn(min = 8.dp))
            Button(onClick = { vm.finishWelcome(name, people) }, shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("welcome-finish")) {
                Text("Bắt đầu lên thực đơn", style = MaterialTheme.typography.titleSmall)
            }
            TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Quay lại") }
        }
    }
}

@Composable private fun StepButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(10.dp), color = Color.White,
        border = BorderStroke(1.dp, KitchenCardBorder), modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.titleLarge, color = if (enabled) KitchenGreen else KitchenMuted.copy(alpha = 0.4f))
        }
    }
}
