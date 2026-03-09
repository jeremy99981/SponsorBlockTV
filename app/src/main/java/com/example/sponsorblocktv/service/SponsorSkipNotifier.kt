package com.example.sponsorblocktv.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.sponsorblocktv.R
import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.presentation.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SponsorSkipNotifier @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun notifySponsorSkipped(videoId: String?, segment: SponsorSegment) {
        if (!canPostNotifications()) return
        if (isDuplicateNotification(videoId, segment)) return
        ensureChannel()

        val contentText = context.getString(
            R.string.skip_notification_content,
            formatTime(segment.startTime),
            formatTime(segment.endTime),
            formatDuration(segment.endTime - segment.startTime)
        )
        val subtitle = videoId?.takeIf { it.isNotBlank() }?.let {
            context.getString(R.string.skip_notification_subtitle, it)
        } ?: context.getString(R.string.skip_notification_subtitle_unknown)

        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            100,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, SKIP_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_ff)
            .setContentTitle(context.getString(R.string.skip_notification_title))
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$contentText\n$subtitle"))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(nextNotificationId(), notification)
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(SKIP_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    SKIP_CHANNEL_ID,
                    context.getString(R.string.skip_notification_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.skip_notification_channel_description)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun formatTime(seconds: Float): String {
        val total = seconds.toInt().coerceAtLeast(0)
        val mins = total / 60
        val secs = total % 60
        return String.format("%02d:%02d", mins, secs)
    }

    private fun formatDuration(seconds: Float): String {
        return "${seconds.toInt().coerceAtLeast(0)}s"
    }

    private fun nextNotificationId(): Int = counter.incrementAndGet()

    private fun isDuplicateNotification(videoId: String?, segment: SponsorSegment): Boolean {
        val now = System.currentTimeMillis()
        val key = buildEventKey(videoId, segment)
        val duplicate = key == lastNotificationKey && (now - lastNotificationAtMs) < DUPLICATE_WINDOW_MS
        if (!duplicate) {
            lastNotificationKey = key
            lastNotificationAtMs = now
        }
        return duplicate
    }

    private fun buildEventKey(videoId: String?, segment: SponsorSegment): String {
        val start = String.format("%.2f", segment.startTime)
        val end = String.format("%.2f", segment.endTime)
        return "${videoId ?: "unknown"}|${segment.category}|$start|$end"
    }

    private companion object {
        const val SKIP_CHANNEL_ID = "sponsorblock_skip_channel"
        const val DUPLICATE_WINDOW_MS = 15_000L
        val counter = AtomicInteger(1000)
        var lastNotificationKey: String? = null
        var lastNotificationAtMs: Long = 0L
    }
}
