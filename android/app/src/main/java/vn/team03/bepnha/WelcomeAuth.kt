package vn.team03.bepnha

import android.content.Intent
import android.util.Patterns
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// Measurements from the "Forgot Password UI Template" (Figma, DSCODE), in Bếp Nhà's colours.
private val FieldBorder = Color(0xFFE1E1E1)
private val TabInactive = Color(0xFFBDBDBD)
private val FieldText = Color(0xFF545454)
private val FieldShape = RoundedCornerShape(12.dp)
private const val TAB_SLIDE_MILLIS = 280
private const val RESEND_SECONDS = 60

/** Where the welcome screen is: the two tabs, then the password reset steps. */
private enum class AuthPage { LOGIN, SIGNUP, FORGOT, SENT }

/** Which button started the sign-in in progress, so only that one shows a spinner. */
private enum class AuthMethod { NONE, EMAIL, GOOGLE }

/**
 * First-run sign-in: email and password (log in or create an account), Google, or the guest trial.
 * "Quên mật khẩu" sends a Firebase reset link by email; the new password is set on Firebase's page.
 */
@Composable fun WelcomeAuth(
    vm: PlannerViewModel,
    actions: NativeActions,
    onGoogle: () -> Boolean = { false },
    onGuest: () -> Unit = {},
    fromWelcome: Boolean = true,
    showGoogle: Boolean = true,
    showGuest: Boolean = true,
    onClose: (() -> Unit)? = null,
) {
    var page by rememberSaveable { mutableStateOf(AuthPage.LOGIN) }
    var email by rememberSaveable { mutableStateOf("") }
    var method by rememberSaveable { mutableStateOf(AuthMethod.NONE) }
    val stepBusy = vm.authBusy || vm.passwordResetBusy
    LaunchedEffect(vm.authBusy) { if (!vm.authBusy && method != AuthMethod.NONE) method = AuthMethod.NONE }
    LaunchedEffect(vm.passwordResetSentTo, vm.passwordResetSentCount) {
        val sent = vm.passwordResetSentTo ?: return@LaunchedEffect
        email = sent
        vm.consumePasswordResetSent()
        page = AuthPage.SENT
    }
    // A sign-in error belongs to the step that produced it; moving to another tab or step clears it.
    val go: (AuthPage) -> Unit = { next ->
        if (!stepBusy) {
            if (next != page) {
                vm.clearAuthError()
                vm.clearPasswordResetError()
            }
            page = next
        }
    }
    BackHandler(enabled = stepBusy || page == AuthPage.FORGOT || page == AuthPage.SENT) {
        if (!stepBusy) go(if (page == AuthPage.SENT) AuthPage.FORGOT else AuthPage.LOGIN)
    }
    val submitEmail: (Boolean, String) -> Unit = { signUp, password ->
        val token = vm.onGoogleSignInStarted()
        if (token != null) {
            method = AuthMethod.EMAIL
            actions.emailAuth(signUp, email.trim(), password) { result ->
                vm.onGoogleSignInResult(result, fromWelcome = fromWelcome, token = token, inlineError = true)
            }
        }
    }
    Column(Modifier.fillMaxSize().background(if (onClose != null) KitchenGreen else Color.Transparent)) {
        // The family-meal photo behind stays visible as a short header, like the family setup step.
        val headerHeight = if (onClose != null) 96.dp else if (page == AuthPage.LOGIN || page == AuthPage.SIGNUP) 168.dp else 96.dp
        Box(Modifier.fillMaxWidth().height(headerHeight)
            .background(if (onClose != null) KitchenGreen else KitchenGreen.copy(alpha = 0.6f)).statusBarsPadding()) {
            if (onClose != null) {
                IconButton(
                    onClick = { if (!stepBusy) onClose() },
                    enabled = !stepBusy,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp).testTag("auth-close"),
                    colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.22f), contentColor = Color.White),
                ) {
                    Icon(Icons.Outlined.Close, "Đóng", Modifier.size(20.dp))
                }
            }
            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(40.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                    KitchenIcon(KitchenGlyph.BOWL, Modifier.size(22.dp), KitchenGreen)
                }
                Text("Bếp Nhà", style = MaterialTheme.typography.headlineSmall, color = Color.White, modifier = Modifier.semantics { heading() })
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Color.White)) {
            val motion = rememberMotionEnabled()
            // The two tabs share one step; the reset steps come after it.
            val step = if (page == AuthPage.SIGNUP) AuthPage.LOGIN else page
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    (fadeIn(tween(ComponentMotionMillis)) + slideInHorizontally(tween(ComponentMotionMillis)) { if (forward) it / 6 else -it / 6 }) togetherWith
                        fadeOut(tween(ComponentMotionMillis))
                },
                label = "auth step",
            ) { shown ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()
                    .padding(horizontal = 24.dp, vertical = 20.dp)) {
                    when (shown) {
                        AuthPage.FORGOT -> ForgotPage(vm, email, { email = it }, actions, onBack = { go(AuthPage.LOGIN) })
                        AuthPage.SENT -> SentPage(vm, email, actions, onBack = { go(AuthPage.FORGOT) }, onDone = { go(AuthPage.LOGIN) })
                        else -> {
                            // The tab bar stays put; only the form below slides, towards the tab that was picked.
                            AuthTabs(page == AuthPage.SIGNUP, enabled = !stepBusy, go)
                            AnimatedContent(
                                targetState = page == AuthPage.SIGNUP,
                                transitionSpec = {
                                    if (!motion) EnterTransition.None togetherWith ExitTransition.None
                                    else {
                                        val dir = if (targetState) 1 else -1
                                        val slide = tween<IntOffset>(TAB_SLIDE_MILLIS, easing = KitchenFastEase)
                                        (slideInHorizontally(slide) { it * dir } + fadeIn(tween(TAB_SLIDE_MILLIS))) togetherWith
                                            (slideOutHorizontally(slide) { -it * dir } + fadeOut(tween(TAB_SLIDE_MILLIS / 2)))
                                    }.using(SizeTransform(clip = false))
                                },
                                label = "auth tab form",
                            ) { signUp ->
                                Column {
                                    CredentialsPage(
                                        vm = vm, signUp = signUp, email = email, onEmail = { email = it },
                                        emailBusy = vm.authBusy && method == AuthMethod.EMAIL,
                                        googleBusy = vm.authBusy && method == AuthMethod.GOOGLE,
                                        showGoogle = showGoogle, showGuest = showGuest,
                                        onTab = go,
                                        onSubmit = { password -> submitEmail(signUp, password) },
                                        onForgot = { go(AuthPage.FORGOT) },
                                        onGoogle = { if (onGoogle()) method = AuthMethod.GOOGLE },
                                        onGuest = onGuest,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun CredentialsPage(
    vm: PlannerViewModel,
    signUp: Boolean,
    email: String,
    onEmail: (String) -> Unit,
    emailBusy: Boolean,
    googleBusy: Boolean,
    showGoogle: Boolean,
    showGuest: Boolean,
    onTab: (AuthPage) -> Unit,
    onSubmit: (String) -> Unit,
    onForgot: () -> Unit,
    onGoogle: () -> Unit,
    onGuest: () -> Unit,
) {
    // Keep plaintext passwords in process memory only — never serialize them to SavedInstanceState Bundle.
    var password by remember(signUp) { mutableStateOf("") }
    var confirm by remember(signUp) { mutableStateOf("") }
    var tried by rememberSaveable(signUp) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val busy = vm.authBusy
    val emailError = when {
        !tried -> null
        email.isBlank() -> "Bạn nhập email nhé."
        !Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches() -> "Email chưa đúng định dạng."
        else -> null
    }
    val strong = PasswordRules.isStrong(password)
    val passwordError = when {
        !tried -> null
        password.isEmpty() -> "Bạn nhập mật khẩu nhé."
        // On sign-up the checklist below says what is missing.
        signUp && !strong -> ""
        else -> null
    }
    val confirmError = if (tried && signUp && confirm != password) "Mật khẩu nhập lại chưa khớp." else null
    val submit = {
        tried = true
        val valid = email.isNotBlank() && Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches() && password.isNotEmpty() &&
            (!signUp || (strong && confirm == password))
        if (valid && !busy) { focus.clearFocus(); onSubmit(password) }
    }
    Spacer(Modifier.height(28.dp))
    AuthField("Email", email, onEmail, "Nhập email của bạn", emailError, ContentType.EmailAddress,
        KeyboardType.Email, ImeAction.Next, tag = "auth-email") { focus.moveFocus(FocusDirection.Down) }
    Spacer(Modifier.height(16.dp))
    AuthField("Mật khẩu", password, { password = it }, if (signUp) "Tạo mật khẩu" else "Nhập mật khẩu", passwordError,
        if (signUp) ContentType.NewPassword else ContentType.Password, KeyboardType.Password,
        if (signUp) ImeAction.Next else ImeAction.Done, password = true, tag = "auth-password") {
        if (signUp) focus.moveFocus(FocusDirection.Down) else submit()
    }
    if (signUp) {
        // Unfolds with the first character typed, so the empty form stays short.
        KitchenReveal(visible = password.isNotEmpty(), label = "password checklist") {
            Column {
                Spacer(Modifier.height(12.dp))
                PasswordChecklist(password, showMissing = tried)
            }
        }
        Spacer(Modifier.height(16.dp))
        AuthField("Nhập lại mật khẩu", confirm, { confirm = it }, "Nhập lại mật khẩu", confirmError, ContentType.NewPassword,
            KeyboardType.Password, ImeAction.Done, password = true, tag = "auth-confirm") { submit() }
    } else {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            TextButton(onClick = onForgot, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("auth-forgot")) {
                Text("Quên mật khẩu?", color = if (busy) TabInactive else KitchenGreen, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    }
    vm.authError?.takeIf { it.isNotBlank() }?.let { message ->
        Spacer(Modifier.height(12.dp))
        AuthBanner(message, tag = "welcome-auth-error")
        if (signUp && message.contains("đã có tài khoản")) {
            TextButton(onClick = { onTab(AuthPage.LOGIN) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Chuyển sang Đăng nhập", color = KitchenGreen, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    Spacer(Modifier.height(if (signUp) 24.dp else 12.dp))
    PrimaryAuthButton(if (signUp) "Tạo tài khoản" else "Đăng nhập", busy = emailBusy, enabled = !busy && !vm.wipeInProgress && !vm.syncDeleting,
        busyText = if (signUp) "Đang tạo tài khoản…" else "Đang đăng nhập…", tag = "auth-submit", onClick = submit)
    if (showGoogle || showGuest) {
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f), thickness = 1.5.dp, color = FieldBorder)
            Text("hoặc", Modifier.padding(horizontal = 16.dp), color = TabInactive, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            HorizontalDivider(Modifier.weight(1f), thickness = 1.5.dp, color = FieldBorder)
        }
        Spacer(Modifier.height(24.dp))
    }
    if (showGoogle) {
        OutlinedButton(
            onClick = onGoogle,
            enabled = !busy && !vm.wipeInProgress && !vm.syncDeleting,
            shape = FieldShape,
            border = BorderStroke(2.dp, FieldBorder),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = KitchenInk),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("welcome-login"),
        ) {
            if (googleBusy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = KitchenGreen)
                Spacer(Modifier.width(10.dp))
                Text(if (vm.authSigningOut) "Đang đăng xuất…" else "Đang đăng nhập…", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            } else {
                // The template draws its 24dp Google mark from a padded image; this keeps the same visible size.
                Box(Modifier.size(24.dp).clip(RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_google), null, Modifier.requiredSize(27.7.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text("Tiếp tục với Google", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
        }
    }
    if (showGuest) {
        if (showGoogle) Spacer(Modifier.height(16.dp))
        // Right under Google and outlined the same way, so it reads as something to tap, not a caption.
        OutlinedButton(
            onClick = onGuest,
            enabled = !busy,
            shape = FieldShape,
            border = BorderStroke(2.dp, FieldBorder),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = KitchenInk),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("welcome-guest"),
        ) {
            Icon(Icons.Outlined.Person, null, Modifier.size(22.dp), tint = KitchenMuted)
            Spacer(Modifier.width(10.dp))
            Text("Dùng thử không cần tài khoản", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
    }
    Spacer(Modifier.height(24.dp))
    val switchText = buildAnnotatedString {
        withStyle(SpanStyle(color = KitchenMuted)) { append(if (signUp) "Đã có tài khoản? " else "Chưa có tài khoản? ") }
        withStyle(SpanStyle(color = if (busy) TabInactive else KitchenGreen)) { append(if (signUp) "Đăng nhập" else "Đăng ký") }
    }
    Text(switchText, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
        .clickable(enabled = !busy, role = Role.Button) { onTab(if (signUp) AuthPage.LOGIN else AuthPage.SIGNUP) }
        .heightIn(min = 48.dp).wrapContentHeight().testTag("auth-switch"),
        textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
}

/** Sign-up password rules, checked as the user types. */
internal object PasswordRules {
    const val MIN_LENGTH = 8

    /** Each rule with whether [password] meets it. Vietnamese letters count as lower or upper case. */
    fun checks(password: String): List<Pair<String, Boolean>> = listOf(
        "Ít nhất $MIN_LENGTH ký tự" to (password.length >= MIN_LENGTH),
        "Có chữ thường (a–z)" to password.any { it.isLowerCase() },
        "Có chữ hoa (A–Z)" to password.any { it.isUpperCase() },
        "Có chữ số (0–9)" to password.any { it.isDigit() },
    )

    fun isStrong(password: String): Boolean = checks(password).all { it.second }
}

/** A tick turns green for each rule the password meets; after a submit, unmet rules turn red. */
@Composable private fun PasswordChecklist(password: String, showMissing: Boolean) {
    Column(Modifier.fillMaxWidth().testTag("auth-password-checklist"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PasswordRules.checks(password).forEachIndexed { index, (rule, met) ->
            val color by animateColorAsState(
                when { met -> KitchenGreen; showMissing -> DietConflictInk; else -> KitchenMuted },
                tween(180), label = "password rule",
            )
            Row(
                Modifier.fillMaxWidth().testTag("auth-rule-$index")
                    .semantics(mergeDescendants = true) { contentDescription = (if (met) "Đã đạt: " else "Chưa đạt: ") + rule },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    if (met) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = color)
                    else Box(Modifier.size(7.dp).background(color, CircleShape))
                }
                Spacer(Modifier.width(10.dp))
                Text(rule, color = color, fontSize = 14.sp, fontWeight = if (met) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

/** "Đăng nhập | Đăng ký": the active tab is green and underlined, as in the template. */
@Composable private fun AuthTabs(signUp: Boolean, enabled: Boolean, onTab: (AuthPage) -> Unit) {
    val motion = rememberMotionEnabled()
    val indicator by animateFloatAsState(if (signUp) 1f else 0f, if (motion) tween(220, easing = KitchenFastEase) else tween(0), label = "auth tab")
    Row(Modifier.fillMaxWidth().selectableGroup().drawBehind {
        val half = size.width / 2
        val inset = 20.dp.toPx()
        val y = size.height - 1.5.dp.toPx()
        drawLine(KitchenGreen, Offset(indicator * half + inset, y), Offset(indicator * half + half - inset, y), strokeWidth = 3.dp.toPx())
    }) {
        listOf(AuthPage.LOGIN to "Đăng nhập", AuthPage.SIGNUP to "Đăng ký").forEach { (tab, label) ->
            val active = (tab == AuthPage.SIGNUP) == signUp
            val color by animateColorAsState(if (active) KitchenGreen else TabInactive, tween(180), label = "auth tab text")
            Box(Modifier.weight(1f).heightIn(min = 52.dp).selectable(active, enabled = enabled, role = Role.Tab) { onTab(tab) }
                .testTag(if (tab == AuthPage.LOGIN) "auth-tab-login" else "auth-tab-signup"), contentAlignment = Alignment.Center) {
                Text(label, color = color, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Label above a 56dp field with a 2dp outline; red outline and message below when the value is not accepted. */
@Composable private fun AuthField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    error: String?,
    autofill: ContentType,
    keyboard: KeyboardType,
    ime: ImeAction,
    password: Boolean = false,
    tag: String,
    onIme: () -> Unit,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val borderColor by animateColorAsState(if (error != null) DietConflictInk else FieldBorder, tween(180), label = "field border")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = KitchenInk, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        BasicTextField(
            value = value,
            onValueChange = { onValue(it.take(254)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = FieldText, fontSize = 16.sp),
            cursorBrush = SolidColor(KitchenGreen),
            visualTransformation = if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ime, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onAny = { onIme() }),
            modifier = Modifier.fillMaxWidth().testTag(tag).semantics {
                contentType = autofill
                if (!error.isNullOrEmpty()) error(error)
            },
            decorationBox = { field ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).border(2.dp, borderColor, FieldShape).padding(start = 20.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text(placeholder, color = TabInactive, fontSize = 16.sp)
                        field()
                    }
                    if (password) IconButton(onClick = { visible = !visible }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            painterResource(if (visible) R.drawable.ic_eye else R.drawable.ic_eye_crossed),
                            if (visible) "Ẩn mật khẩu" else "Hiện mật khẩu",
                            Modifier.size(20.dp),
                            tint = if (visible) KitchenGreen else Color(0xFFB5B5B5),
                        )
                    }
                }
            },
        )
        // An empty error only marks the outline red; the message is shown elsewhere (the password checklist).
        if (!error.isNullOrEmpty()) Text(error, color = DietConflictInk, fontSize = 14.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable private fun PrimaryAuthButton(label: String, busy: Boolean, enabled: Boolean, busyText: String, tag: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = FieldShape,
        colors = ButtonDefaults.buttonColors(containerColor = KitchenGreen, contentColor = Color.White,
            disabledContainerColor = KitchenGreen.copy(alpha = 0.45f), disabledContentColor = Color.White),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
            Spacer(Modifier.width(10.dp))
            Text(busyText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        } else Text(label, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@Composable private fun AuthBanner(message: String, tag: String) {
    Surface(color = DietConflictInk.copy(alpha = 0.08f), shape = FieldShape, border = BorderStroke(1.dp, DietConflictInk.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag)) {
        Text(message, Modifier.padding(horizontal = 14.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = DietConflictInk)
    }
}

/** The template's round back button above a step title. */
@Composable private fun StepHeader(title: String, subtitle: String, enabled: Boolean = true, onBack: () -> Unit) {
    Surface(onClick = onBack, enabled = enabled, shape = CircleShape, color = Color(0xFFECECEC), modifier = Modifier.size(42.dp).testTag("auth-back")) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", Modifier.size(20.dp), tint = if (enabled) KitchenInk else TabInactive)
        }
    }
    Spacer(Modifier.height(26.dp))
    Text(title, color = KitchenInk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
    if (subtitle.isNotBlank()) {
        Spacer(Modifier.height(12.dp))
        Text(subtitle, color = KitchenMuted, fontSize = 15.sp, lineHeight = 22.sp)
    } else Spacer(Modifier.height(12.dp))
}

@Composable private fun ForgotPage(vm: PlannerViewModel, email: String, onEmail: (String) -> Unit, actions: NativeActions, onBack: () -> Unit) {
    var tried by rememberSaveable { mutableStateOf(false) }
    val sending = vm.passwordResetBusy
    val failure = vm.passwordResetError
    val focus = LocalFocusManager.current
    val valid = Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val send = {
        tried = true
        if (valid && !sending) {
            focus.clearFocus()
            vm.requestPasswordReset(email, actions.sendPasswordReset)
        }
    }
    StepHeader("Quên mật khẩu", "Nhập email bạn dùng cho Bếp Nhà. Mình sẽ gửi link để bạn đặt mật khẩu mới.", enabled = !sending, onBack = onBack)
    Spacer(Modifier.height(28.dp))
    AuthField("Email", email, { onEmail(it); vm.clearPasswordResetError() }, "Nhập email của bạn",
        if (tried && !valid) "Email chưa đúng định dạng." else null, ContentType.EmailAddress,
        KeyboardType.Email, ImeAction.Send, tag = "auth-reset-email") { send() }
    failure?.let { Spacer(Modifier.height(12.dp)); AuthBanner(it, tag = "auth-reset-error") }
    Spacer(Modifier.height(24.dp))
    PrimaryAuthButton("Gửi link đặt lại", busy = sending, enabled = !sending, busyText = "Đang gửi…", tag = "auth-reset-send", onClick = send)
}

@Composable private fun SentPage(vm: PlannerViewModel, email: String, actions: NativeActions, onBack: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var wait by rememberSaveable { mutableIntStateOf(RESEND_SECONDS) }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    var lastSentCount by rememberSaveable { mutableIntStateOf(vm.passwordResetSentCount) }
    val resending = vm.passwordResetBusy
    val error = vm.passwordResetError
    LaunchedEffect(vm.passwordResetSentCount) {
        if (vm.passwordResetSentCount < lastSentCount) {
            // Process death restored lastSentCount while the new ViewModel started at 0.
            lastSentCount = vm.passwordResetSentCount
        } else if (vm.passwordResetSentCount > lastSentCount) {
            lastSentCount = vm.passwordResetSentCount
            note = "Đã gửi lại. Bạn xem cả mục Thư rác nhé."
            wait = RESEND_SECONDS
        }
    }
    LaunchedEffect(error) {
        if (error != null) note = error
    }
    LaunchedEffect(wait) { if (wait > 0) { delay(1_000); wait-- } }
    StepHeader("Kiểm tra email", "", enabled = !resending, onBack = onBack)
    // Same wording whether or not the address has an account, so the screen never reveals who is registered.
    Text(buildAnnotatedString {
        append("Nếu ")
        withStyle(SpanStyle(color = KitchenInk, fontWeight = FontWeight.SemiBold)) { append(email.trim()) }
        append(" có tài khoản Bếp Nhà, bạn sẽ nhận được thư kèm link đặt lại mật khẩu. Mở thư, bấm link rồi đăng nhập bằng mật khẩu mới.")
    }, color = KitchenMuted, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.testTag("auth-sent-text"))
    Spacer(Modifier.height(24.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(96.dp).background(KitchenSoft, CircleShape).border(1.5.dp, KitchenGreen.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Email, null, Modifier.size(40.dp), tint = KitchenGreen)
        }
    }
    Spacer(Modifier.height(28.dp))
    PrimaryAuthButton("Mở ứng dụng email", busy = false, enabled = true, busyText = "", tag = "auth-open-mail") {
        val intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isFailure) note = "Chưa tìm thấy ứng dụng email trên máy. Bạn mở hộp thư bằng trình duyệt nhé."
    }
    note?.let { Spacer(Modifier.height(12.dp)); Text(it, color = if (error != null) DietConflictInk else KitchenMuted, fontSize = 14.sp) }
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text("Chưa nhận được thư?", color = KitchenMuted, fontSize = 15.sp)
        TextButton(
            onClick = { vm.requestPasswordReset(email, actions.sendPasswordReset) },
            enabled = wait == 0 && !resending,
            modifier = Modifier.heightIn(min = 48.dp).testTag("auth-resend"),
        ) {
            Text(if (wait > 0) "Gửi lại (${wait}s)" else if (resending) "Đang gửi…" else "Gửi lại",
                color = if (wait > 0 || resending) TabInactive else KitchenGreen, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
    }
    TextButton(onClick = onDone, enabled = !resending, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("auth-back-to-login")) {
        Text("Quay lại đăng nhập", color = if (resending) TabInactive else KitchenGreen, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}
