package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R
import com.example.util.hasNotificationPermission

object NoSignalNotificationManager {
    private const val TAG = "NoSignalNotif"

    const val CHANNEL_SERVICE = "nosignal_service"
    const val CHANNEL_MESSAGES = "nosignal_messages"
    const val CHANNEL_INVITES = "nosignal_invites"

    const val NOTIF_ID_SERVICE = 1001
    const val NOTIF_ID_FAMILY_CHAT = 1002
    const val NOTIF_ID_DIRECT_MESSAGE = 1003
    const val NOTIF_ID_INVITE = 1004
    const val NOTIF_ID_MEMBER_JOINED = 1005

    const val EXTRA_OPEN_TAB = "com.example.extra.OPEN_TAB"

    private const val BRAND_COLOR = 0xFFC84B28.toInt()
    private const val MAX_STACKED_LINES = 6
    private const val ALERT_COOLDOWN_MS = 2500L

    private val lock = Any()
    private val unreadFamilyLines = ArrayDeque<String>()
    private val unreadDirectLines = ArrayDeque<String>()
    private var lastFamilyAlertMs = 0L
    private var lastDirectAlertMs = 0L

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            "Background receiving",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps No Signal ready to receive encrypted messages nearby with zero internet."
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }

        val messagesChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            "Messages",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming encrypted family chat and direct messages."
            enableVibration(true)
            setShowBadge(true)
        }

        val invitesChannel = NotificationChannel(
            CHANNEL_INVITES,
            "Family invites & updates",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Encrypted family invitations and when someone joins your circle."
            enableVibration(true)
            setShowBadge(true)
        }

        manager.createNotificationChannels(listOf(serviceChannel, messagesChannel, invitesChannel))
    }

    fun buildServiceNotification(
        context: Context,
        title: String,
        body: String,
        openTab: String = "home"
    ): Notification {
        ensureChannels(context)
        val stopIntent = Intent(context, NoSignalBackgroundService::class.java).apply {
            action = NoSignalBackgroundService.ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            context,
            201,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openAppPendingIntent(context, openTab, 101))
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    fun updateServiceNotification(
        context: Context,
        title: String,
        body: String,
        openTab: String = "home"
    ) {
        if (!hasNotificationPermission(context)) return
        postSafely(context, NOTIF_ID_SERVICE, buildServiceNotification(context, title, body, openTab))
    }

    fun showFamilyMessage(
        context: Context,
        familyName: String,
        senderName: String,
        messageText: String
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val cleanSender = senderName.trim().ifBlank { "Family member" }
        val cleanText = messageText.trim().replace('\n', ' ').take(180)
        if (cleanText.isEmpty()) return

        val (lines, quiet) = synchronized(lock) {
            unreadFamilyLines.addLast("$cleanSender: $cleanText")
            while (unreadFamilyLines.size > MAX_STACKED_LINES) unreadFamilyLines.removeFirst()
            val now = System.currentTimeMillis()
            val isQuiet = now - lastFamilyAlertMs < ALERT_COOLDOWN_MS
            if (!isQuiet) lastFamilyAlertMs = now
            unreadFamilyLines.toList() to isQuiet
        }

        val count = lines.size
        val title = familyName.trim().ifBlank { "Family Chat" }
        val summary = if (count == 1) "$cleanSender: $cleanText" else "$count new encrypted messages"
        val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
        lines.forEach { style.addLine(it) }

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle("No Signal")
            .setContentText(if (count == 1) "New encrypted family message" else "$count new encrypted family messages")
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(if (count == 1) NotificationCompat.BigTextStyle().bigText(summary) else style)
            .setNumber(count)
            .setAutoCancel(true)
            .setOnlyAlertOnce(quiet)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(openAppPendingIntent(context, "family_chat", 102))
            .build()

        postSafely(context, NOTIF_ID_FAMILY_CHAT, notification)
    }

    fun showDirectMessage(
        context: Context,
        senderName: String,
        messageText: String
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val cleanSender = senderName.trim().ifBlank { "Nearby contact" }
        val cleanText = messageText.trim().replace('\n', ' ').take(180)
        if (cleanText.isEmpty()) return

        val (lines, quiet) = synchronized(lock) {
            unreadDirectLines.addLast("$cleanSender: $cleanText")
            while (unreadDirectLines.size > MAX_STACKED_LINES) unreadDirectLines.removeFirst()
            val now = System.currentTimeMillis()
            val isQuiet = now - lastDirectAlertMs < ALERT_COOLDOWN_MS
            if (!isQuiet) lastDirectAlertMs = now
            unreadDirectLines.toList() to isQuiet
        }

        val count = lines.size
        val title = if (count == 1) cleanSender else "Direct messages"
        val summary = if (count == 1) cleanText else "$count new encrypted messages"
        val style = NotificationCompat.InboxStyle().setBigContentTitle("Direct messages")
        lines.forEach { style.addLine(it) }

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle("No Signal")
            .setContentText(if (count == 1) "New encrypted message" else "$count new encrypted messages")
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(if (count == 1) NotificationCompat.BigTextStyle().bigText(summary) else style)
            .setNumber(count)
            .setAutoCancel(true)
            .setOnlyAlertOnce(quiet)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(openAppPendingIntent(context, "messages", 103))
            .build()

        postSafely(context, NOTIF_ID_DIRECT_MESSAGE, notification)
    }

    fun showFamilyInvite(
        context: Context,
        senderName: String,
        familyName: String
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val cleanSender = senderName.trim().ifBlank { "Nearby phone" }
        val cleanFamily = familyName.trim().ifBlank { "Family Circle" }
        val body = "$cleanSender invited you to join \"$cleanFamily\". Tap to reply."

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_INVITES)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle("No Signal")
            .setContentText("New encrypted family invite")
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_INVITES)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle("Encrypted family invite")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(openAppPendingIntent(context, "family", 104))
            .build()

        postSafely(context, NOTIF_ID_INVITE, notification)
    }

    fun showFamilyMemberJoined(
        context: Context,
        memberName: String,
        familyName: String
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val cleanMember = memberName.trim().ifBlank { "Family member" }
        val cleanFamily = familyName.trim().ifBlank { "your family circle" }

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_INVITES)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle("No Signal")
            .setContentText("Family circle updated")
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_INVITES)
            .setSmallIcon(R.drawable.ic_stat_nosignal)
            .setColor(BRAND_COLOR)
            .setContentTitle("$cleanMember joined")
            .setContentText("Now connected in $cleanFamily.")
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(openAppPendingIntent(context, "family", 105))
            .build()

        postSafely(context, NOTIF_ID_MEMBER_JOINED, notification)
    }

    fun clearFamilyMessages(context: Context) {
        synchronized(lock) { unreadFamilyLines.clear() }
        cancelSafely(context, NOTIF_ID_FAMILY_CHAT)
    }

    fun clearDirectMessages(context: Context) {
        synchronized(lock) { unreadDirectLines.clear() }
        cancelSafely(context, NOTIF_ID_DIRECT_MESSAGE)
    }

    fun clearInvites(context: Context) {
        cancelSafely(context, NOTIF_ID_INVITE)
        cancelSafely(context, NOTIF_ID_MEMBER_JOINED)
    }

    private fun openAppPendingIntent(context: Context, tab: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, tab)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun postSafely(context: Context, id: Int, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission not granted for id=$id: ${e.message}")
        } catch (e: Exception) {
            Log.w(TAG, "Could not post notification id=$id: ${e.message}")
        }
    }

    private fun cancelSafely(context: Context, id: Int) {
        try {
            NotificationManagerCompat.from(context).cancel(id)
        } catch (_: Exception) {
        }
    }
}
