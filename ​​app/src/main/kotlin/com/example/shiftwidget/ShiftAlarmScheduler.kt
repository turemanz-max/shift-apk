package com.example.shiftwidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

object ShiftAlarmScheduler {

    private fun parseHm(hm: String?, defH: Int, defM: Int): Pair<Int, Int> {
        if (hm.isNullOrBlank() || !hm.contains(":")) return defH to defM
        val parts = hm.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: defH
        val m = parts.getOrNull(1)?.toIntOrNull() ?: defM
        return h.coerceIn(0, 23) to m.coerceIn(0, 59)
    }

    fun cancelAllAlarms(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (rc in 1000..1030) {
            val intent = Intent(context, ShiftAlarmReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context, rc, intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }
    }

    fun scheduleNextAlarms(context: Context) {
        val prefs = context.getSharedPreferences("shift_prefs", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("alarm_enabled", true)
        cancelAllAlarms(context)
        if (!enabled) return

        val team = prefs.getString("my_team", "B") ?: "B"
        val dayStr = prefs.getString("alarm_day_time", "05:20")
        val nightStr = prefs.getString("alarm_night_time", "17:00")
        val eveStr = prefs.getString("alarm_eve_time", "21:00")
        val dayOn = !dayStr.isNullOrBlank()
        val nightOn = !nightStr.isNullOrBlank()
        val eveOn = !eveStr.isNullOrBlank()
        val (dayH, dayM) = parseHm(dayStr, 5, 20)
        val (nightH, nightM) = parseHm(nightStr, 17, 0)
        val (eveH, eveM) = parseHm(eveStr, 21, 0)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else true

        val now = LocalDateTime.now()
        var requestCode = 1000
        for (dayOffset in 0..6) {
            val date = LocalDate.now().plusDays(dayOffset.toLong())
            val shift = ShiftWidgetProvider.getShift(team, date)
            val nextShift = ShiftWidgetProvider.getShift(team, date.plusDays(1))

            val targets = mutableListOf<Triple<Int, Int, String>>()
            when (shift) {
                "주" -> if (dayOn) targets.add(Triple(dayH, dayM, "주간 출근 알람입니다!"))
                "야" -> if (nightOn) targets.add(Triple(nightH, nightM, "야간 출근 알람입니다!"))
                "휴" -> {
                    if (eveOn && (nextShift == "주" || nextShift == "야")) {
                        val nextLabel = if (nextShift == "주") "주간" else "야간"
                        targets.add(Triple(eveH, eveM, "내일은 $nextLabel 출근일입니다!"))
                    }
                }
            }

            for ((hh, mm, msg) in targets) {
                val triggerDt = date.atTime(hh, mm)
                if (triggerDt.isAfter(now)) {
                    val triggerMs = triggerDt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val intent = Intent(context, ShiftAlarmReceiver::class.java).apply {
                        putExtra("alarm_title", "${team}조 교대근무 알람")
                        putExtra("alarm_body", msg)
                        putExtra("notif_id", requestCode)
                    }
                    val pi = PendingIntent.getBroadcast(
                        context, requestCode, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        if (canExact) {
                            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
                        } else {
                            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
                        }
                    } else {
                        alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerMs, pi)
                    }
                }
                requestCode++
            }
        }
    }
}
