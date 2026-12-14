package com.example.myapplicationproject.utils

import com.example.myapplicationproject.models.Trip
import com.example.myapplicationproject.models.TripLog
import java.util.Calendar
import java.util.TimeZone

data class CalculationResult(
    val startPrepTime: Long, // 開始準備時間
    val latestDepartureTime: Long, // 最晚出門時間
    val estimatedArrivalAtStop: Long, // 預估抵達停車/下車地點時間
    val estimatedArrivalAtDestination: Long // 預估到達實際目的地時間
)

data class PersonalizedSuggestion(
    val suggestedPrepMins: Int,
    val suggestedTravelMins: Int,
    val suggestedLastMileMins: Int,
    val sampleCount: Int
)

data class EffectiveTimeValues(
    val prepMins: Int,
    val travelMins: Int,
    val lastMileMins: Int,
    val isPersonalized: Boolean,
    val sampleCount: Int
)

data class NextTripTimesResult(
    val targetArrivalMillis: Long, // 下一次的抵達期限
    val calcResult: CalculationResult, // 下一次的起身／出門／預估抵達時間
    val isBetweenDepartureAndArrival: Boolean // 現在是否介於今天出門時間與抵達時間之間
)

/**
 * 準時出門助手 - 時間計算與個人化數據分析工具
 * 時區：跟隨手機目前的時區設定（每次計算時重新讀取），支援跨午夜處理
 */
object TimeCalculator {

    private val timeZone: TimeZone get() = TimeZone.getDefault()

    /**
     * 核心時間計算公式：
     * 最晚出門時間 ＝ 抵達期限 － 交通時間 － 最後一段時間 (停車/步行) － 緩衝時間 － (雨天加算)
     * 開始準備時間 ＝ 最晚出門時間 － 準備時間
     */
    fun calculateTripTimes(
        arrivalDeadline: Long,
        prepMins: Int,
        travelMins: Int,
        lastMileMins: Int,
        bufferMins: Int,
        rainBufferMins: Int = 0,
        isRainyDay: Boolean = false
    ): CalculationResult {
        val totalMarginMins = travelMins + lastMileMins + bufferMins + (if (isRainyDay) rainBufferMins else 0)

        val latestDepartureCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = arrivalDeadline
            add(Calendar.MINUTE, -totalMarginMins)
        }
        val latestDepartureTime = latestDepartureCal.timeInMillis

        val startPrepCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = latestDepartureTime
            add(Calendar.MINUTE, -prepMins)
        }
        val startPrepTime = startPrepCal.timeInMillis

        val arrStopCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = latestDepartureTime
            add(Calendar.MINUTE, travelMins)
        }
        val estimatedArrivalAtStop = arrStopCal.timeInMillis

        val arrDestCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = estimatedArrivalAtStop
            add(Calendar.MINUTE, lastMileMins)
        }
        val estimatedArrivalAtDestination = arrDestCal.timeInMillis

        return CalculationResult(
            startPrepTime = startPrepTime,
            latestDepartureTime = latestDepartureTime,
            estimatedArrivalAtStop = estimatedArrivalAtStop,
            estimatedArrivalAtDestination = estimatedArrivalAtDestination
        )
    }

    /**
     * 共用時間計算與中位數邏輯：若有 5 筆以上完整紀錄則使用中位數，否則使用 Trip 預設值
     */
    fun getEffectiveTimeValues(trip: Trip, logs: List<TripLog>): EffectiveTimeValues {
        val completeLogs = logs.filter { it.tripId == trip.id && it.isComplete && it.actualPrepMins > 0 }
        if (completeLogs.size >= 5) {
            val suggestion = calculatePersonalizedSuggestion(completeLogs)
            if (suggestion != null) {
                return EffectiveTimeValues(
                    prepMins = suggestion.suggestedPrepMins,
                    travelMins = suggestion.suggestedTravelMins,
                    lastMileMins = suggestion.suggestedLastMileMins,
                    isPersonalized = true,
                    sampleCount = suggestion.sampleCount
                )
            }
        }
        return EffectiveTimeValues(
            prepMins = trip.prepMins,
            travelMins = trip.travelMins,
            lastMileMins = trip.lastMileMins,
            isPersonalized = false,
            sampleCount = completeLogs.size
        )
    }

    fun getEffectiveTripTimes(
        trip: Trip,
        logs: List<TripLog>,
        arrivalDeadline: Long = trip.arrivalDeadline
    ): CalculationResult {
        val values = getEffectiveTimeValues(trip, logs)
        return calculateTripTimes(
            arrivalDeadline = arrivalDeadline,
            prepMins = values.prepMins,
            travelMins = values.travelMins,
            lastMileMins = values.lastMileMins,
            bufferMins = trip.bufferMins,
            rainBufferMins = trip.rainBufferMins,
            isRainyDay = trip.isRainyDay
        )
    }

    /**
     * 共用算式：依「現在」算出下一次行程的抵達、出門、起身時間。
     * 首頁顯示、倒數與提醒排程都呼叫這個函式，避免資料庫裡舊的 arrivalDeadline 隔天過期。
     * - 現在介於今天的出門時間與抵達時間之間 → isBetweenDepartureAndArrival = true，下一次改算明天
     * - 今天的抵達時間已過 → 下一次改算明天
     * - 其他 → 下一次就是今天
     */
    fun getNextTripTimes(
        trip: Trip,
        logs: List<TripLog>,
        now: Long = System.currentTimeMillis()
    ): NextTripTimesResult {
        val tz = timeZone
        val deadline = Calendar.getInstance(tz).apply { timeInMillis = trip.arrivalDeadline }
        val todayArrival = Calendar.getInstance(tz).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, deadline.get(Calendar.HOUR_OF_DAY))
            set(Calendar.MINUTE, deadline.get(Calendar.MINUTE))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayCalc = getEffectiveTripTimes(trip, logs, todayArrival.timeInMillis)
        val isBetween = now >= todayCalc.latestDepartureTime && now < todayArrival.timeInMillis

        if (now < todayCalc.latestDepartureTime) {
            return NextTripTimesResult(todayArrival.timeInMillis, todayCalc, false)
        }
        val tomorrowArrival = (todayArrival.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        return NextTripTimesResult(
            targetArrivalMillis = tomorrowArrival.timeInMillis,
            calcResult = getEffectiveTripTimes(trip, logs, tomorrowArrival.timeInMillis),
            isBetweenDepartureAndArrival = isBetween
        )
    }

    /**
     * M3 定位圍欄用：昨天、今天、明天三次行程的（出門時間, 抵達期限）。
     * 包含昨天與明天，是為了處理跨午夜的行程（例如 00:30 出門）。
     */
    fun getTripWindows(
        trip: Trip,
        logs: List<TripLog>,
        now: Long = System.currentTimeMillis()
    ): List<TripWindow> {
        val tz = timeZone
        val deadline = Calendar.getInstance(tz).apply { timeInMillis = trip.arrivalDeadline }
        return (-1..1).map { dayOffset ->
            val arrival = Calendar.getInstance(tz).apply {
                timeInMillis = now
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, deadline.get(Calendar.HOUR_OF_DAY))
                set(Calendar.MINUTE, deadline.get(Calendar.MINUTE))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            TripWindow(getEffectiveTripTimes(trip, logs, arrival).latestDepartureTime, arrival)
        }
    }

    /**
     * 首頁倒數文字。介於今天出門與抵達之間顯示「已過出門時間」，不使用「遲到」等負面字眼。
     * 剩餘分鐘無條件進位，出門前不會顯示 0 分鐘。
     */
    fun departureCountdownText(next: NextTripTimesResult, now: Long): String {
        if (next.isBetweenDepartureAndArrival) return "已過出門時間"
        val remainingMs = next.calcResult.latestDepartureTime - now
        if (remainingMs <= 0) return "已過出門時間"
        val mins = ((remainingMs + 59_999) / 60_000).toInt()
        return if (mins >= 60) "距離出門還有 ${mins / 60} 小時 ${mins % 60} 分鐘"
        else "距離出門還有 $mins 分鐘"
    }

    /**
     * 保持向下相容的兩段計算
     */
    fun calculateDepartureTime(meetingTime: Long, travelMins: Int, bufferMins: Int): Long {
        return calculateTripTimes(meetingTime, 0, travelMins, 0, bufferMins).latestDepartureTime
    }

    fun calculatePrepStartTime(departureTime: Long, prepMins: Int): Long {
        val calendar = Calendar.getInstance(timeZone).apply {
            timeInMillis = departureTime
            add(Calendar.MINUTE, -prepMins)
        }
        return calendar.timeInMillis
    }

    /**
     * 根據過去累積 5+ 筆實際耗時紀錄，使用中位數 (Median) 提供個人化估算建議
     */
    fun calculatePersonalizedSuggestion(logs: List<TripLog>): PersonalizedSuggestion? {
        val completeLogs = logs.filter { it.isComplete && it.actualPrepMins > 0 }
        if (completeLogs.size < 5) return null

        val prepList = completeLogs.map { it.actualPrepMins }.sorted()
        val travelList = completeLogs.map { it.actualTravelMins }.sorted()
        val lastMileList = completeLogs.map { it.actualLastMileMins }.sorted()

        val medianPrep = getMedian(prepList)
        val medianTravel = getMedian(travelList)
        val medianLastMile = getMedian(lastMileList)

        return PersonalizedSuggestion(
            suggestedPrepMins = medianPrep,
            suggestedTravelMins = medianTravel,
            suggestedLastMileMins = medianLastMile,
            sampleCount = completeLogs.size
        )
    }

    private fun getMedian(sortedList: List<Int>): Int {
        val size = sortedList.size
        return if (size % 2 == 1) {
            sortedList[size / 2]
        } else {
            (sortedList[size / 2 - 1] + sortedList[size / 2]) / 2
        }
    }
}
