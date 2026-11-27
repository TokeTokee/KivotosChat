package com.mrfeng.kivotoschat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.mrfeng.kivotoschat.ui.theme.KivotosChatTheme

class MainActivity : ComponentActivity() {
    private lateinit var vm: ChatViewModel
    private val askNotifications = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    override fun onResume() { super.onResume(); vm.onAppResumed() }
    override fun onPause() { vm.onAppPaused(); super.onPause() }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent); setIntent(intent); vm.requestedMessageId=intent.getStringExtra("messageId")?.takeIf{it.matches(Regex("[A-Za-z0-9_:-]{1,180}"))} ?: messageIdFromLink(intent.dataString); vm.requestedMode = modeFromLink(intent.dataString) ?: intent.getStringExtra("chatMode")?.takeIf{it in setOf("dialogue","story")}; vm.requestedConversationId = conversationFromLink(intent.dataString) ?: intent.getStringExtra("conversationId")
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ResourceSettings.load(applicationContext)
        val preferences = AppPreferences.get(applicationContext)
        enableEdgeToEdge()
        vm = ChatRuntime.get(applicationContext)
        ChatNotifications.channels(applicationContext)
        val notifications = NtfyStore(applicationContext)
        if (notifications.enabled()) startNtfy(applicationContext)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !notifications.prefs.getBoolean("asked-chat-notifications", false)) {
            notifications.prefs.edit().putBoolean("asked-chat-notifications", true).apply()
            askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        vm.requestedMessageId=intent.getStringExtra("messageId")?.takeIf{it.matches(Regex("[A-Za-z0-9_:-]{1,180}"))} ?: messageIdFromLink(intent.dataString); vm.requestedMode = modeFromLink(intent.dataString) ?: intent.getStringExtra("chatMode")?.takeIf{it in setOf("dialogue","story")}; vm.requestedConversationId = conversationFromLink(intent.dataString) ?: intent.getStringExtra("conversationId")
        val cardBatch=ViewModelProvider(this)[RoleCardBatch::class.java]
        setContent {
            val darkTheme = when (preferences.themeMode) {
                AppThemeMode.FOLLOW_SYSTEM -> isSystemInDarkTheme()
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }
            SideEffect {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
                    ) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.argb(230, 255, 255, 255),
                        android.graphics.Color.argb(128, 27, 27, 27)
                    ) { darkTheme }
                )
            }
            KivotosChatTheme(darkTheme = darkTheme) { ChatApp(vm,cardBatch) }
        }
    }
}





