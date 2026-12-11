package vn.team03.bepnha

import android.Manifest
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.imageResource
import androidx.fragment.app.FragmentActivity
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import vn.team03.bepnha.voice.VoiceController
import vn.team03.bepnha.voice.VoiceErrorKind
import vn.team03.bepnha.voice.VoicePermission
import vn.team03.bepnha.voice.VoiceState

data class NativeActions(
    val notifications: () -> Unit,
    val exactAlarms: () -> Unit,
    val calendar: (List<CookingTask>) -> Unit,
    val copy: (String) -> Unit,
    val pickTime: (LocalTime, (LocalTime) -> Unit) -> Unit,
    /** Android speech-to-text; the recognised words go to the fridge list or the chat. */
    val listen: () -> Unit = {},
    /** Opens the system share sheet; the user picks the app and recipient. */
    val share: (String) -> Unit = {},
    val canUseAppLock: () -> Boolean = { false },
    val authenticate: (title: String, subtitle: String, onSuccess: () -> Unit, onFailure: (String) -> Unit) -> Unit =
        { _, _, onSuccess, _ -> onSuccess() },
    val signInWithGoogle: (onResult: (AuthResult) -> Unit) -> Unit = { onResult ->
        onResult(AuthResult.Error(GoogleAuthManager.NOT_CONFIGURED_MESSAGE))
    },
    val signOutGoogle: (onDone: () -> Unit) -> Unit = { it() },
    /** Email and password: sign in to an existing account, or create one when signUp is true. */
    val emailAuth: (signUp: Boolean, email: String, password: String, onResult: (AuthResult) -> Unit) -> Unit = { _, _, _, onResult ->
        onResult(AuthResult.Error(GoogleAuthManager.EMAIL_NOT_CONFIGURED_MESSAGE))
    },
    /** Sends a password reset link; onDone gets null when sent, or a message. */
    val sendPasswordReset: (email: String, onDone: (String?) -> Unit) -> Unit = { _, onDone -> onDone(GoogleAuthManager.EMAIL_NOT_CONFIGURED_MESSAGE) },
    val sendEmailVerification: (onDone: (String?) -> Unit) -> Unit = { it(GoogleAuthManager.EMAIL_NOT_CONFIGURED_MESSAGE) },
    /** Reloads the signed-in account, e.g. after the email was verified in the mail app. */
    val refreshAccount: (onResult: (AccountRefreshResult) -> Unit) -> Unit = { it(AccountRefreshResult.Loaded(null)) },
)

/** Entirely native Android entry point. UI is rendered by Jetpack Compose. */
class MainActivity : FragmentActivity() {
    private val planner by lazy { ViewModelProvider(this)[PlannerViewModel::class.java] }
    private val fridgeVoice = lazy {
        VoiceController.create(applicationContext).also { controller ->
            lifecycleScope.launch {
                controller.state.collect { state ->
                    when (state) {
                        is VoiceState.Result -> {
                            controller.reset()
                            planner.receiveSpeech(state.text)
                        }
                        is VoiceState.Error -> {
                            controller.reset()
                            toast(when (state.kind) {
                                VoiceErrorKind.NoNetwork, VoiceErrorKind.Unsupported -> VoiceController.OFFLINE_MESSAGE
                                VoiceErrorKind.NoPermission -> "Bạn có thể cấp quyền micro hoặc nhập chữ."
                                VoiceErrorKind.NotHeard -> "Chưa nghe rõ. Bạn có thể nói lại hoặc nhập chữ."
                            })
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen()
        else toast("Bạn có thể cấp quyền micro hoặc nhập chữ.")
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        planner.refreshPermissions()
    }
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == RESULT_OK && !text.isNullOrBlank()) planner.receiveSpeech(text)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val viewModel = planner
        viewModel.voiceFactory = { app ->
            VoiceController.create(app).apply {
                onlineFallbackEnabled = { viewModel.state.security.cloudAiEnabled }
                onOfflineUnavailable = {
                    Toast.makeText(app, VoiceController.OFFLINE_MESSAGE, Toast.LENGTH_LONG).show()
                }
            }
        }
        val paper = KitchenPaper.toArgb()
        val surface = KitchenSurface.toArgb()
        enableEdgeToEdge(SystemBarStyle.light(paper, paper), SystemBarStyle.light(surface, surface))
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        ReminderStore.createChannel(this)
        // A reminder tap is handled once. Recreation (rotation, dark mode, restore after the process was killed)
        // and reopening from Recents bring back the same intent; handling it again would close the chat and
        // drop its pending answer. New taps arrive in onNewIntent.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            planner.openNotification(intent)
        }
        val actions = NativeActions(::requestNotifications, ::requestExactAlarms, ::openCalendar, { text ->
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Bếp Nhà", text))
            planner.showMessage("Đã sao chép danh sách đi chợ.")
        }, { initial, selected ->
            TimePickerDialog(this, { _, hour, minute -> selected(LocalTime.of(hour, minute)) },
                initial.hour, initial.minute, true).show()
        }, ::listen, ::shareText,
            canUseAppLock = { AppLockManager.canAuthenticate(this) },
            authenticate = { title, subtitle, onSuccess, onFailure ->
                AppLockManager.authenticate(this, title, subtitle, onSuccess, onFailure)
            },
            signInWithGoogle = { onResult ->
                val capturedEpoch = planner.currentAuthEpoch()
                lifecycleScope.launch {
                    val result = try {
                        GoogleAuthManager.signInWithGoogle(
                            this@MainActivity,
                            shouldProceed = { planner.isAuthEpochActive(capturedEpoch) },
                        )
                    } catch (cancelled: CancellationException) {
                        onResult(AuthResult.Cancelled)
                        throw cancelled
                    }
                    onResult(result)
                }
            },
            signOutGoogle = { onDone ->
                planner.runSignOut(
                    signOutAction = { GoogleAuthManager.signOut(applicationContext) },
                    onDone = onDone,
                )
            },
            emailAuth = { signUp, email, password, onResult ->
                val capturedEpoch = planner.currentAuthEpoch()
                val appContext = applicationContext
                planner.launchAuthTask {
                    val proceed = { planner.isAuthEpochActive(capturedEpoch) }
                    val result = try {
                        if (signUp) GoogleAuthManager.signUpWithEmail(appContext, email, password, proceed)
                        else GoogleAuthManager.signInWithEmail(appContext, email, password, proceed)
                    } catch (cancelled: CancellationException) {
                        onResult(AuthResult.Cancelled)
                        throw cancelled
                    }
                    onResult(result)
                }
            },
            sendPasswordReset = { email, onDone ->
                val appContext = applicationContext
                planner.launchAuthTask { onDone(GoogleAuthManager.sendPasswordReset(appContext, email)) }
            },
            sendEmailVerification = { onDone ->
                val appContext = applicationContext
                planner.launchAuthTask { onDone(GoogleAuthManager.sendEmailVerification(appContext)) }
            },
            refreshAccount = { onResult ->
                val appContext = applicationContext
                planner.launchAuthTask { onResult(GoogleAuthManager.refreshAccount(appContext)) }
            },
        )
        if (planner.state.security.screenProtectionEnabled) window.setFlags(FLAG_SECURE, FLAG_SECURE)
        setContent {
            BepNhaTheme {
                val darkHeader = !planner.appLocked && planner.showWelcome
                val screenProtectionEnabled = planner.state.security.screenProtectionEnabled
                val simpleMode = planner.state.simpleMode
                val baseDensity = androidx.compose.ui.platform.LocalDensity.current
                val effectiveDensity = androidx.compose.runtime.remember(baseDensity, simpleMode) {
                    if (simpleMode) androidx.compose.ui.unit.Density(baseDensity.density, maxOf(baseDensity.fontScale, 1.15f))
                    else baseDensity
                }
                val statusBarColor by androidx.compose.animation.animateColorAsState(
                    if (darkHeader) KitchenGreen else KitchenPaper,
                    androidx.compose.animation.core.tween(240, easing = KitchenFastEase), label = "status bar",
                )
                SideEffect {
                    if (screenProtectionEnabled) window.setFlags(FLAG_SECURE, FLAG_SECURE)
                    else window.clearFlags(FLAG_SECURE)
                    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !darkHeader
                    if (Build.VERSION.SDK_INT < 35) {
                        @Suppress("DEPRECATION")
                        window.statusBarColor = statusBarColor.toArgb()
                    }
                }
                val mealPhoto = ImageBitmap.imageResource(R.drawable.family_meal)
                CompositionLocalProvider(
                    LocalMealPhoto provides mealPhoto,
                    LocalSimpleMode provides simpleMode,
                    androidx.compose.ui.platform.LocalDensity provides effectiveDensity,
                ) { BepNhaApp(planner, actions) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        planner.onAppForegrounded()
    }

    override fun onStop() {
        if (fridgeVoice.isInitialized()) fridgeVoice.value.reset()
        planner.onAppBackgrounded()
        super.onStop()
    }

    override fun onDestroy() {
        if (fridgeVoice.isInitialized()) fridgeVoice.value.release()
        super.onDestroy()
    }

    override fun onResume() { super.onResume(); planner.refreshPermissions() }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent); planner.openNotification(intent)
    }

    private fun requestNotifications() {
        if (ReminderStore.canNotify(this)) return
        val preferences = ReminderStore.preferences(this)
        val asked = preferences.getBoolean("asked_notifications", false)
        if (Build.VERSION.SDK_INT >= 33 && (!asked || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            preferences.edit().putBoolean("asked_notifications", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun requestExactAlarms() {
        if (Build.VERSION.SDK_INT >= 31 && !ReminderStore.canScheduleExact(this)) {
            try { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) }
            catch (exception: ActivityNotFoundException) { toast("Thiết bị không có mục cấp quyền nhắc đúng giờ.") }
        }
    }

    private fun openCalendar(tasks: List<CookingTask>) {
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, tasks.first().at)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, tasks.last().at)
            .putExtra(CalendarContract.Events.TITLE, "Vào bếp cùng Bếp Nhà")
            .putExtra(CalendarContract.Events.EVENT_TIMEZONE, "Asia/Ho_Chi_Minh")
            .putExtra(CalendarContract.Events.DESCRIPTION, tasks.joinToString("\n") { "${PlannerEngine.time(it.at)} — ${it.title}" })
        try { startActivity(intent) }
        catch (exception: ActivityNotFoundException) { toast("Bạn cần cài ứng dụng lịch để thêm sự kiện.") }
    }

    private fun listen() {
        val allowOnlineFallback = planner.state.security.cloudAiEnabled
        if (!allowOnlineFallback) {
            if (VoicePermission.isGranted(this)) {
                fridgeVoice.value.start(allowOnlineFallback = allowOnlineFallback)
            } else {
                microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Tủ lạnh nhà bạn có gì?")
        try { speech.launch(intent) }
        catch (exception: ActivityNotFoundException) { toast("Máy chưa có dịch vụ nhận giọng nói. Bạn có thể gõ thay.") }
    }

    private fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        try { startActivity(Intent.createChooser(send, "Gửi danh sách đi chợ")) }
        catch (exception: ActivityNotFoundException) { toast("Không có ứng dụng nào để chia sẻ.") }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
