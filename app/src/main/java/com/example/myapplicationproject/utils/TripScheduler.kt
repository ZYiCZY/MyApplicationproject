package com.example.myapplicationproject.utils

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.models.Trip
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

object TripScheduler {

    const val REQUEST_CODE_EVENING = 1001
    const val REQUEST_CODE_DEPARTURE = 1002
    const val REQUEST_CODE_SNOOZE = 1003          // 出門提醒延後 5 分鐘（每次只能一次）
    const val REQUEST_CODE_TEST_DEPARTURE = 1998  // 設定頁「測試現在起身畫面」
    const val REQUEST_CODE_TEST = 1999

    fun canScheduleExactAlarms(context: Context): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    /**
     * 讀出目前行程並重新排程提醒。開啟 App、開機、改時間／時區、鬧鐘權限開啟時呼叫。
     * 會存取資料庫，請在背景執行緒呼叫。
     */
    fun rescheduleCurrentTrip(context: Context) {
        val trip = DatabaseHelper(context).getTrips().firstOrNull() ?: return
        scheduleTripReminders(context, trip)
    }

    fun scheduleTripReminders(context: Context, trip: Trip) {
        val dbHelper = DatabaseHelper(context)
        val logs = dbHelper.getTripLogsByTripId(trip.id)
        val now = System.currentTimeMillis()

        // 與首頁顯示共用同一套算法：以「出門時間」為基準，今天的出門時間已過就排明天
        val nextTimes = TimeCalculator.getNextTripTimes(trip, logs, now)
        val targetArrivalCal = Calendar.getInstance(TimeZone.getDefault()).apply {
            timeInMillis = nextTimes.targetArrivalMillis
        }
        val departureTime = nextTimes.calcResult.latestDepartureTime

        // 計算該次行程前一天的 21:00 提醒時間
        val eveningCal = (targetArrivalCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, -1)
            set(Calendar.HOUR_OF_DAY, 21)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val eveningMillis = eveningCal.timeInMillis

        // 取消先前的舊提醒
        cancelTripReminders(context)

        // 1. 前一晚 21:00 必帶物品提醒 (若未過期則排程)
        if (eveningMillis > now) {
            val itemsText = trip.mustBringItems.trim()
            val messageStr = if (itemsText.isNotBlank()) {
                String.format(Locale.getDefault(), "明天的行程：%s。記得帶：%s", trip.destinationName, itemsText.replace(",", "、"))
            } else {
                String.format(Locale.getDefault(), "明天的行程：%s", trip.destinationName)
            }
            ReminderManager.scheduleReminder(
                context = context,
                tripId = trip.id,
                title = "前一晚必帶物品提醒",
                message = messageStr,
                triggerTime = eveningMillis,
                requestCode = REQUEST_CODE_EVENING
            )
        }

        // 2. 出門時間提醒 (若未過期則排程)
        if (departureTime > now) {
            ReminderManager.scheduleReminder(
                context = context,
                tripId = trip.id,
                title = "出門提醒 (準時出門助手)",
                message = "現在出門",
                triggerTime = departureTime,
                requestCode = REQUEST_CODE_DEPARTURE
            )
        }
    }

    fun cancelTripReminders(context: Context) {
        ReminderManager.cancelReminder(context, REQUEST_CODE_EVENING)
        ReminderManager.cancelReminder(context, REQUEST_CODE_DEPARTURE)
        ReminderManager.cancelReminder(context, REQUEST_CODE_SNOOZE)
    }
}
