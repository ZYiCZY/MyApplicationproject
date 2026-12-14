package com.example.myapplicationproject.utils

/**
 * 進行中的四階段打卡進度（存在手機裡，App 被關掉也不會遺失）。
 * leftHomeAuto / parkedAuto = true 表示這個時間是定位圍欄自動記錄的，不是手動按的。
 */
data class CheckInProgress(
    val tripId: String = "",
    val startPrep: Long? = null,
    val leftHome: Long? = null,
    val leftHomeAuto: Boolean = false,
    val parked: Long? = null,
    val parkedAuto: Boolean = false
) {
    val isEmpty: Boolean get() = startPrep == null && leftHome == null && parked == null
}

/** 行程的有效時間範圍：只有在這段時間內，定位圍欄的進出才算這次行程。 */
data class TripWindow(val departure: Long, val arrival: Long)

/**
 * M3 定位圍欄自動記錄的判斷規則（純 Kotlin，可單元測試）。
 *
 * 定位圍欄只能知道「離開住處範圍」與「進入目的地範圍」，
 * 無法知道起床、停好車或坐進教室，所以：
 * - 離開住處 → 自動記錄「2. 出門」
 * - 進入目的地範圍 → 自動記錄「3. 抵達目的地附近（停車）」
 * - 1. 開始準備、4. 到達座位 仍由使用者手動按
 */
object CheckInRules {

    /** 出門時間前 90 分鐘起算，避免把前一晚出門買宵夜記成上學 */
    const val WINDOW_BEFORE_DEPARTURE_MS = 90 * 60 * 1000L

    /** 抵達期限後 60 分鐘內仍接受（晚到也要記錄真實耗時） */
    const val WINDOW_AFTER_ARRIVAL_MS = 60 * 60 * 1000L

    /** 進度保留上限：超過 16 小時沒按「到達」就視為放棄，隔天重新開始 */
    const val STALE_AFTER_MS = 16 * 60 * 60 * 1000L

    fun isWithinTripWindow(now: Long, windows: List<TripWindow>): Boolean =
        windows.any { now >= it.departure - WINDOW_BEFORE_DEPARTURE_MS && now <= it.arrival + WINDOW_AFTER_ARRIVAL_MS }

    fun isStale(progress: CheckInProgress, now: Long): Boolean {
        val oldest = listOfNotNull(progress.startPrep, progress.leftHome, progress.parked).minOrNull() ?: return false
        return now - oldest > STALE_AFTER_MS
    }

    /** 離開住處範圍。回傳 null 表示這次不記錄。 */
    fun onLeaveHome(progress: CheckInProgress, tripId: String, now: Long, inWindow: Boolean): CheckInProgress? {
        if (!inWindow) return null
        if (progress.leftHome != null) return null // 已經記錄過（手動或自動），不覆蓋
        if (progress.parked != null) return null // 已經到目的地了
        if (progress.startPrep != null && now < progress.startPrep) return null
        return progress.copy(tripId = tripId, leftHome = now, leftHomeAuto = true)
    }

    /**
     * 回到住處範圍（例如忘了帶安全帽回家拿）。
     * 只清掉「自動」記錄的出門時間，下次離開時重新記錄；手動按的不動。
     */
    fun onReturnHome(progress: CheckInProgress): CheckInProgress? {
        if (progress.leftHome == null || !progress.leftHomeAuto) return null
        if (progress.parked != null) return null
        return progress.copy(leftHome = null, leftHomeAuto = false)
    }

    /** 進入目的地範圍。回傳 null 表示這次不記錄。 */
    fun onEnterDestination(progress: CheckInProgress, tripId: String, now: Long, inWindow: Boolean): CheckInProgress? {
        if (!inWindow) return null
        if (progress.parked != null) return null
        if (progress.leftHome != null && now <= progress.leftHome) return null
        return progress.copy(tripId = tripId, parked = now, parkedAuto = true)
    }
}
