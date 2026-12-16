package com.example.byokchat.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.example.byokchat.MainActivity
import com.example.byokchat.R
import com.example.byokchat.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/**
 * Foreground service (mediaPlayback) that keeps web media playing
 * with the screen off / while multitasking, and shows the controls.
 *
 * The controller is [BrowserBackgroundMedia] on the browser session;
 * this service only holds the foreground lifecycle + notification and
 * forwards button presses. It is started when media is first seen
 * playing (normally while the app is on screen, which Android
 * requires) and stopped by the controller when playback ends, the tab
 * closes, or the user turns background playback off.
 */
class BrowserMediaService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var media: BrowserBackgroundMedia

    override fun onCreate() {
        super.onCreate()
        media = applicationContext.container.browserSession.backgroundMedia
            ?: run {
                stopSelf()
                return
            }
        createChannel()
        scope.launch {
            media.state
                .distinctUntilChangedBy {
                    listOf(it?.tabId, it?.playing, it?.title, it?.artist, it?.showSkipButtons, it?.incognito, it?.playError)
                }
                .collect { state ->
                    if (state != null) {
                        runCatching {
                            getSystemService(NotificationManager::class.java)
                                ?.notify(NOTIFICATION_ID, buildNotification(state))
                        }
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!::media.isInitialized) {
            stopSelf()
            return START_NOT_STICKY
        }
        val state = media.state.value
        // Must go foreground promptly after startForegroundService.
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(state),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        when (intent?.action) {
            ACTION_PLAY -> media.onControl(MediaControl.PLAY)
            ACTION_PAUSE -> media.onControl(MediaControl.PAUSE)
            ACTION_NEXT -> media.onControl(MediaControl.NEXT)
            ACTION_PREVIOUS -> media.onControl(MediaControl.PREVIOUS)
            ACTION_STOP -> media.onControl(MediaControl.STOP)
            else -> Unit
        }
        if (state == null && intent?.action == null) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (::media.isInitialized) media.onServiceDestroyed()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Background playback", NotificationManager.IMPORTANCE_LOW)
                .apply { setSound(null, null) },
        )
    }

    private fun buildNotification(state: BackgroundMediaState?): Notification {
        val appName = getString(R.string.app_name)
        val (title, text) = state?.let { notificationText(it, appName) }
            ?: (appName to "Playing in the browser")
        val open = PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tov)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        val actions = mutableListOf<Int>()
        if (state?.showSkipButtons == true) {
            builder.addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_previous, "Previous",
                    actionIntent(ACTION_PREVIOUS, REQUEST_PREVIOUS),
                ).build(),
            )
            actions += actions.size
        }
        builder.addAction(
            Notification.Action.Builder(
                if (state?.playing == true) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play,
                if (state?.playing == true) "Pause" else "Play",
                actionIntent(
                    if (state?.playing == true) ACTION_PAUSE else ACTION_PLAY,
                    REQUEST_TOGGLE,
                ),
            ).build(),
        )
        actions += actions.size
        if (state?.showSkipButtons == true) {
            builder.addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_next, "Next",
                    actionIntent(ACTION_NEXT, REQUEST_NEXT),
                ).build(),
            )
            actions += actions.size
        }
        builder.addAction(
            Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Stop",
                actionIntent(ACTION_STOP, REQUEST_STOP),
            ).build(),
        )
        media.mediaSessionToken()?.let { token ->
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(*actions.toIntArray()),
            )
        }
        return builder.build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, BrowserMediaService::class.java).setAction(action)
        return PendingIntent.getService(
            this, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        const val ACTION_PLAY = "com.example.byokchat.browser.MEDIA_PLAY"
        const val ACTION_PAUSE = "com.example.byokchat.browser.MEDIA_PAUSE"
        const val ACTION_NEXT = "com.example.byokchat.browser.MEDIA_NEXT"
        const val ACTION_PREVIOUS = "com.example.byokchat.browser.MEDIA_PREVIOUS"
        const val ACTION_STOP = "com.example.byokchat.browser.MEDIA_STOP"
        private const val CHANNEL_ID = "browser_media"
        private const val NOTIFICATION_ID = 1003
        private const val REQUEST_OPEN = 8101
        private const val REQUEST_PREVIOUS = 8102
        private const val REQUEST_TOGGLE = 8103
        private const val REQUEST_NEXT = 8104
        private const val REQUEST_STOP = 8105
    }
}
