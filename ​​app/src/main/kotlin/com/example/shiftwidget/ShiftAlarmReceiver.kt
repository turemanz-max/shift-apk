package com.example.shiftwidget

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat

class ShiftAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_STOP_ALARM = "com.example.shiftwidget.ACTION_STOP_ALARM"
        private var alarmPlayer: MediaPlayer? = null

        fun stopAlarmSound() {
            try {
                alarmPlayer?.let {
                    if (it.isPlaying) it.stop()
                    it.release()
                }
            } catch (_: Exception) {}
            alarmPlayer = null
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_STOP_ALARM) {
            stopAlarmSound()
            val nid = intent.getIntExtra("notif_id", 2001)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(nid)
            return
        }

        val title = intent.getStringExtra("alarm_title") ?: "교대근무 알람"
        val body = intent.getStringExtra("alarm_body") ?: "근무 일정을 확인하세요."
        val notifId = intent.getIntExtra("notif_id", 2001)

        val prefs = context.getSharedPreferences("shift_prefs", Context.MODE_PRIVATE)
        val customUriStr = prefs.getString("alarm_sound_uri", "") ?: ""
        val alarmSound = if (customUriStr.isNotBlank()) {
            Uri.parse(customUriStr)
        } else {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }

        val channelId = "shift_alarm_channel_v2"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "교대근무 알람",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                setSound(null, null)
            }
            nm.createNotificationChannel(channel)
        }

        // Play selected alarm music/ringtone via alarm stream (up to 30 seconds)
        stopAlarmSound()
        try {
            alarmPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(context.applicationContext, alarmSound)
                isLooping = true
                prepare()
                start()
            }
            Handler(Looper.getMainLooper()).postDelayed({ stopAlarmSound() }, 30000L)
        } catch (_: Exception) {}

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, notifId, launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, ShiftAlarmReceiver::class.java).apply {
            action = ACTION_STOP_ALARM
            putExtra("notif_id", notifId)
        }
        val stopPi = PendingIntent.getBroadcast(
            context, notifId + 5000, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_shift)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setDeleteIntent(stopPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "알람 끄기", stopPi)
            .setContentIntent(pi)
            .build()

        nm.notify(notifId, notif)
        ShiftAlarmScheduler.scheduleNextAlarms(context)
    }
}
