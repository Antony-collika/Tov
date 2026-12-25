package com.example.byokchat

import android.graphics.Color
import android.os.Bundle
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
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.example.byokchat.browser.SharedLink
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

class MainActivity : FragmentActivity() {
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
        handleShareIntent(intent)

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
        handleShareIntent(intent)
    }

    /**
     * A link shared from another app (ACTION_SEND text/plain) or a
     * tapped http/https link opened with Tov (ACTION_VIEW): extract
     * the URL and hand it to AppNav, which opens it in a new user tab
     * in the Browser — private from the AI by default, on cold start
     * (onCreate) and warm start (onNewIntent, singleTop) alike. The
     * link is cleared from the intent so a recreation (rotation) does
     * not open it a second time.
     */
    private fun handleShareIntent(intent: Intent?) {
        intent ?: return
        val url = SharedLink.urlFromIntent(
            action = intent.action,
            type = intent.type,
            text = intent.getStringExtra(Intent.EXTRA_TEXT),
            subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
            data = intent.dataString,
        ) ?: return
        intent.removeExtra(Intent.EXTRA_TEXT)
        intent.removeExtra(Intent.EXTRA_SUBJECT)
        intent.data = null
        container.pendingBrowserUrl.value = url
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
