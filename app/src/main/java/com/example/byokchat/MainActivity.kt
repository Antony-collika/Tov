package com.example.byokchat

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.example.byokchat.browser.WebViewActivityContext
import com.example.byokchat.chat.AppVisibility
import com.example.byokchat.chat.ChatNotifier
import com.example.byokchat.data.ThemeMode
import com.example.byokchat.ui.AppNav
import com.example.byokchat.ui.theme.ByokTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var permissionResult: CompletableDeferred<Unit>? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            permissionResult?.complete(Unit)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // B31 trial: WebViews are created with this activity's context
        // (weakly held, replaced on recreation, cleared on destroy).
        WebViewActivityContext.register(this)
        val settings = container.settings
        handleNotificationIntent(intent)

        // Cho phép công cụ (lịch...) xin quyền Android khi cần
        container.permissions.requester = { perms ->
            val d = CompletableDeferred<Unit>()
            permissionResult = d
            withContext(Dispatchers.Main) { permissionLauncher.launch(perms) }
            d.await()
        }

        setContent {
            val mode by settings.themeMode.collectAsState()
            // App-owned themes (Duy 29/11/2026): the app's colours never
            // follow the Android system mode. A stored SYSTEM choice is
            // treated as Light — the theme is chosen in-app (Light/Dark/
            // Ocean/Forest/Ember). Only Dark gets the dark system bars.
            val dark = mode == ThemeMode.DARK
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            ByokTheme(mode) {
                Surface(Modifier.fillMaxSize()) { AppNav() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.inForeground = true
    }

    override fun onStop() {
        AppVisibility.inForeground = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    /** Bấm vào thông báo "AI đã trả lời": nhờ AppNav mở đúng cuộc trò chuyện. */
    private fun handleNotificationIntent(intent: Intent?) {
        val id = intent?.getStringExtra(ChatNotifier.EXTRA_CONVERSATION_ID) ?: return
        intent?.removeExtra(ChatNotifier.EXTRA_CONVERSATION_ID)
        container.pendingConversation.value = id
    }

    override fun onResume() {
        super.onResume()
        // Kiểm tra lại quyền truy cập thư mục làm việc (có thể đã bị thu hồi / xóa).
        // refreshIfStale: App.onCreate đã refresh() lúc khởi động nên lần
        // onResume đầu tiên ngay sau đó không hỏi lại nhà cung cấp tài
        // liệu một lần nữa — chỉ kiểm tra lại khi lần trước đã cũ.
        lifecycleScope.launch(Dispatchers.IO) { container.fs.refreshIfStale() }
    }

    override fun onDestroy() {
        WebViewActivityContext.unregister(this)
        if (isFinishing) container.permissions.requester = null
        super.onDestroy()
    }
}
