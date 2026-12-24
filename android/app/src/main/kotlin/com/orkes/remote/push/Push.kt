package com.orkes.remote.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.orkes.remote.BuildConfig
import com.orkes.remote.ui.MainActivity

object Push {
    private const val PREFERENCES = "push"
    private const val TOKEN = "token"
    const val CHANNEL = "agents"

    const val DESKTOP = "desktop"
    const val CHAT = "chat"

    @Volatile
    private var token: String? = null

    fun token(): String? = token

    fun start(context: Context) {
        token = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(TOKEN, null)
        if (BuildConfig.FIREBASE_APPID.isEmpty() || BuildConfig.FIREBASE_PROJECTID.isEmpty()) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Agents", NotificationManager.IMPORTANCE_HIGH),
        )
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId(BuildConfig.FIREBASE_APPID)
                    .setApiKey(BuildConfig.FIREBASE_APIKEY)
                    .setProjectId(BuildConfig.FIREBASE_PROJECTID)
                    .setGcmSenderId(BuildConfig.FIREBASE_SENDERID)
                    .build(),
            )
        }
        FirebaseMessaging.getInstance().token.addOnSuccessListener { keep(context, it) }
    }

    internal fun keep(context: Context, value: String) {
        token = value
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(TOKEN, value).apply()
    }
}

class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Push.keep(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val notification = message.notification ?: return
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(Push.DESKTOP, message.data[Push.DESKTOP])
            .putExtra(Push.CHAT, message.data[Push.CHAT])
        val open = PendingIntent.getActivity(
            this,
            message.data[Push.CHAT].hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val shown = android.app.Notification.Builder(this, Push.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(notification.title)
            .setContentText(notification.body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(message.data[Push.CHAT].hashCode(), shown)
    }
}
