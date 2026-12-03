package com.example.shiftwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class ShiftWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        // 패턴: 주주휴휴야야휴휴 (8일 주기)
        private val PATTERN = listOf("주", "주", "휴", "휴", "야", "야", "휴", "휴")
        // 기준일: 2026-11-24 (D조=주간 시작(0), B조=야간 시작(4), A조=휴(6), C조=휴(2))
        private val BASE_DATE = LocalDate.of(2026, 11, 24)
        private val TEAM_OFFSETS = mapOf(
            "A" to 6,
            "B" to 4,
            "C" to 2,
            "D" to 0
        )

        fun getShift(team: String, date: LocalDate): String {
            val offset = TEAM_OFFSETS[team] ?: 4
            val days = ChronoUnit.DAYS.between(BASE_DATE, date).toInt()
            val idx = (((days + offset) % PATTERN.size) + PATTERN.size) % PATTERN.size
            return PATTERN[idx]
        }

        private fun getKoreanDow(date: LocalDate): String {
            return when (date.dayOfWeek.value) {
                1 -> "월"
                2 -> "화"
                3 -> "수"
                4 -> "목"
                5 -> "금"
                6 -> "토"
                else -> "일"
            }
        }

        private fun getCircleDrawable(shift: String): Int {
            return when (shift) {
                "주" -> R.drawable.widget_circle_day
                "야" -> R.drawable.widget_circle_night
                else -> R.drawable.widget_circle_off
            }
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val prefs = context.getSharedPreferences("shift_prefs", Context.MODE_PRIVATE)
            val myTeam = prefs.getString("my_team", "B") ?: "B"

            val today = LocalDate.now()
            val tomorrow = today.plusDays(1)

            val todayShift = getShift(myTeam, today)
            val tomorrowShift = getShift(myTeam, tomorrow)

            fun dateColor(d: LocalDate): Int = when (d.dayOfWeek.value) {
                6 -> 0xFF60A5FA.toInt()
                7 -> 0xFFF87171.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
            fun shiftTextColor(s: String): Int = if (s == "주") 0xFF111827.toInt() else 0xFFFFFFFF.toInt()

            val views = RemoteViews(context.packageName, R.layout.widget_shift_2day)
            val todayLabel = String.format("%02d/%02d", today.monthValue, today.dayOfMonth)
            val tmrLabel = String.format("%02d/%02d", tomorrow.monthValue, tomorrow.dayOfMonth)
            views.setTextViewText(R.id.tv_today_day, todayLabel)
            views.setTextViewText(R.id.tv_today_dow, getKoreanDow(today))
            views.setTextColor(R.id.tv_today_day, dateColor(today))
            views.setTextColor(R.id.tv_today_dow, dateColor(today))
            views.setTextViewText(R.id.tv_today_shift, todayShift)
            views.setTextColor(R.id.tv_today_shift, shiftTextColor(todayShift))
            views.setInt(R.id.tv_today_shift, "setBackgroundResource", getCircleDrawable(todayShift))

            views.setTextViewText(R.id.tv_tmr_day, tmrLabel)
            views.setTextViewText(R.id.tv_tmr_dow, getKoreanDow(tomorrow))
            views.setTextColor(R.id.tv_tmr_day, dateColor(tomorrow))
            views.setTextColor(R.id.tv_tmr_dow, dateColor(tomorrow))
            views.setTextViewText(R.id.tv_tmr_shift, tomorrowShift)
            views.setTextColor(R.id.tv_tmr_shift, shiftTextColor(tomorrowShift))
            views.setInt(R.id.tv_tmr_shift, "setBackgroundResource", getCircleDrawable(tomorrowShift))

            // 위젯 터치 시 근무표(MainActivity) 바로 열기
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                putExtra("open_tab", "calendar")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            val pendingIntent = PendingIntent.getActivity(
                context, 1001 + appWidgetId, launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            views.setOnClickPendingIntent(R.id.widget_col_left, pendingIntent)
            views.setOnClickPendingIntent(R.id.widget_col_right, pendingIntent)
            views.setOnClickPendingIntent(R.id.tv_today_shift, pendingIntent)
            views.setOnClickPendingIntent(R.id.tv_tmr_shift, pendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun updateAllWidgets(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(android.content.ComponentName(context, ShiftWidgetProvider::class.java))
            for (id in ids) {
                updateAppWidget(context, mgr, id)
            }
        }
    }
}
