package com.example.myapplicationproject.utils

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.models.Trip
import com.example.myapplicationproject.models.TripLog
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class NextTripTimesResult(
    val targetArrivalMillis: Long,
    val calcResult: CalculationResult,
    val isBetweenDepartureAndArrival: Boolean
)

object TripScheduler {

    const val REQUEST_CODE_EVENING = 1001
    const val REQUEST_CODE_DEPARTURE = 1002
    const val REQUEST_CODE_SNOOZE = 1003
    const val REQUEST_CODE_TEST_WAKEUP = 1998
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
     * 共用算式：計算下一次行程的抵達時間、倒推出門/起身時間及介於出門與抵達之間的狀態
     */
    fun getNextTripTimes(
        trip: Trip,
        logs: List<TripLog>,
        now: Long = System.currentTimeMillis()
    ): NextTripTimesResult {
        val tz = TimeZone.getDefault()

        val calDeadline = Calendar.getInstance(tz).apply {
            timeInMillis = trip.arrivalDeadline
        }
        val hour = calDeadline.get(Calendar.HOUR_OF_DAY)
        val minute = calDeadline.get(Calendar.MINUTE)

        // 當日目標抵達時間
        val todayArrivalCal = Calendar.getInstance(tz).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayArrivalMillis = todayArrivalCal.timeInMillis

        // 當日倒推時間
        val todayCalc = TimeCalculator.getEffectiveTripTimes(trip, logs, todayArrivalMillis)

        val targetArrivalCal: Calendar
        val calc: CalculationResult
        val isBetween: Boolean

        if (now >= todayCalc.latestDepartureTime && now < todayArrivalMillis) {
            // 現在介於今天的出門時間與今天的抵達時間之間
            isBetween = true
            targetArrivalCal = (todayArrivalCal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, 1)
            }
            calc = TimeCalculator.getEffectiveTripTimes(trip, logs, targetArrivalCal.timeInMillis)
        } else if (now >= todayArrivalMillis) {
            // 今天的抵達時間已過
            isBetween = false
            targetArrivalCal = (todayArrivalCal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, 1)
            }
            calc = TimeCalculator.getEffectiveTripTimes(trip, logs, targetArrivalCal.timeInMillis)
        } else {
            // 今天的出門時間尚未到
            isBetween = false
            targetArrivalCal = todayArrivalCal
            calc = todayCalc
        }

        return NextTripTimesResult(
            targetArrivalMillis = targetArrivalCal.timeInMillis,
            calcResult = calc,
            isBetweenDepartureAndArrival = isBetween
        )
    }

    fun scheduleTripReminders(context: Context, trip: Trip) {
        val dbHelper = DatabaseHelper(context)
        val logs = dbHelper.getTripLogsByTripId(trip.id)
        val now = System.currentTimeMillis()

        val nextTimes = getNextTripTimes(trip, logs, now)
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
