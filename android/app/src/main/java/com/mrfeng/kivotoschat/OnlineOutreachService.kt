package com.mrfeng.kivotoschat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Keeps the shared online scheduler available after the user leaves the Activity. */
class OnlineOutreachService : Service() {
    private var vm: ChatViewModel? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val preferences = AppPreferences.get(this)
        if (intent?.action == STOP) {
            preferences.updateBackgroundOnlineProactive(false)
            stopSelf()
            return START_NOT_STICKY
        }
        val controller = ChatRuntime.get(this)
        try {
            val notification = notification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: RuntimeException) {
            controller.onBackgroundOnlineOutreachState(false, "Android 未能启动后台在线联系。回到应用后可重试。")
            stopSelf()
            return START_NOT_STICKY
        }
        if (preferences.allowsProactive && preferences.onlineProactiveEnabled && preferences.backgroundOnlineProactiveEnabled) {
            vm = controller
            controller.onBackgroundOnlineOutreachState(true)
        } else {
            controller.onBackgroundOnlineOutreachState(false)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        vm?.onBackgroundOnlineOutreachState(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "后台在线主动联系", NotificationManager.IMPORTANCE_LOW))
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), pendingFlags)
        val stop = PendingIntent.getService(this, NOTIFICATION_ID,
            Intent(this, OnlineOutreachService::class.java).setAction(STOP), pendingFlags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("后台在线主动联系已开启")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "关闭后台联系", stop).build())
            .build()
    }

    private companion object {
        const val STOP = "com.mrfeng.kivotoschat.STOP_BACKGROUND_ONLINE_OUTREACH"
        const val CHANNEL = "background-online-outreach"
        const val NOTIFICATION_ID = 31048
    }
}
