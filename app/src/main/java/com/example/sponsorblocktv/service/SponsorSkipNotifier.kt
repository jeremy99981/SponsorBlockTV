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
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt

@Singleton
class SponsorSkipNotifier @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun notifySponsorSkipped(videoId: String?, segment: SponsorSegment) {
        if (!canPostNotifications()) return
        val eventFingerprint = buildEventFingerprint(videoId, segment)
        if (isDuplicateNotification(eventFingerprint)) return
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
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(eventFingerprint.toNotificationId(), notification)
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

    @Synchronized
    private fun isDuplicateNotification(eventFingerprint: String): Boolean {
        val now = System.currentTimeMillis()
        pruneRecentNotifications(now)
        val previousAt = recentNotifications[eventFingerprint]
        val duplicate = previousAt != null && (now - previousAt) < DUPLICATE_WINDOW_MS
        if (!duplicate) {
            recentNotifications[eventFingerprint] = now
        }
        return duplicate
    }

    private fun buildEventFingerprint(videoId: String?, segment: SponsorSegment): String {
        val startDeci = (segment.startTime.coerceAtLeast(0f) * 10f).roundToInt()
        val endDeci = (segment.endTime.coerceAtLeast(0f) * 10f).roundToInt()
        val safeVideoId = videoId?.takeIf { it.isNotBlank() } ?: "unknown"
        return "$safeVideoId|${segment.category}|$startDeci|$endDeci"
    }

    private fun String.toNotificationId(): Int {
        val raw = hashCode()
        val hashed = if (raw == Int.MIN_VALUE) Int.MAX_VALUE else abs(raw)
        return if (hashed == 0) DEFAULT_NOTIFICATION_ID else hashed
    }

    private fun pruneRecentNotifications(nowMs: Long) {
        val iterator = recentNotifications.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if ((nowMs - entry.value) > DUPLICATE_WINDOW_MS) {
                iterator.remove()
            }
        }
    }

    private companion object {
        const val SKIP_CHANNEL_ID = "sponsorblock_skip_channel"
        const val DUPLICATE_WINDOW_MS = 45_000L
        const val DEFAULT_NOTIFICATION_ID = 1000
        val recentNotifications = LinkedHashMap<String, Long>()
    }
}
