package com.example.myapplicationproject.utils

import android.content.Context
import com.example.myapplicationproject.models.Trip
import com.example.myapplicationproject.models.TripLog
import kotlin.math.max

/** 預計抵達訊息的對象（S1：公司／朋友／老師三種範本） */
enum class EtaAudience(val label: String) {
    TEACHER("老師"),
    WORK("公司"),
    FRIEND("朋友")
}

/** 依目前打卡進度算出的預計抵達時間 */
data class EtaEstimate(
    val etaMillis: Long,
    val deadlineMillis: Long,
    val lateMinutes: Int // 0 = 來得及
)

/**
 * S1 預計抵達通知的判斷與訊息（純 Kotlin，可單元測試）。
 *
 * 訪談發現：快遲到時說「快到了」是因為說「會晚 15 分鐘」很丟臉。
 * 所以 App 算出真實的預計抵達時間，讓使用者一鍵告知；訊息語氣中性，不用「抱歉」等自責字眼，
 * 而且一定由使用者確認後才開啟分享，不會自動代發。
 */
object EtaRules {
    private const val MINUTE = 60 * 1000L

    /** 已告知對方後，預計抵達時間又晚了這麼多，才再提醒一次 */
    const val RESHARE_THRESHOLD_MS = 5 * MINUTE

    /** 訊息裡不能出現的自責字眼 */
    val FORBIDDEN_WORDS = listOf("抱歉", "對不起", "不好意思", "歹勢", "sorry", "Sorry")

    /** 現在落在哪一次行程的時段內（出門前 90 分鐘到抵達後 60 分鐘）；不在任何時段回傳 null */
    fun currentWindow(windows: List<TripWindow>, now: Long): TripWindow? =
        windows.firstOrNull { CheckInRules.isWithinTripWindow(now, listOf(it)) }

    /**
     * 預計抵達時間：
     * - 已到目的地附近（停車）→ 停車時間 ＋ 最後一哩
     * - 已出門 → 出門時間 ＋ 路上 ＋ 最後一哩（已經超過的話，至少還要最後一哩）
     * - 還沒出門 → 現在與出門時間較晚者 ＋ 路上 ＋ 最後一哩
     * travelMins 已包含雨天加時。
     */
    fun estimate(
        window: TripWindow,
        travelMins: Int,
        lastMileMins: Int,
        progress: CheckInProgress,
        now: Long
    ): EtaEstimate {
        val travel = travelMins * MINUTE
        val lastMile = lastMileMins * MINUTE
        val raw = when {
            progress.parked != null -> max(now, progress.parked + lastMile)
            progress.leftHome != null -> max(progress.leftHome + travel + lastMile, now + lastMile)
            else -> max(now, window.departure) + travel + lastMile
        }
        // 進位到整分鐘，畫面上的「HH:mm 到」與「晚 N 分鐘」才會一致（抵達期限本身是整分鐘）
        val eta = (raw + MINUTE - 1) / MINUTE * MINUTE
        val late = ((eta - window.arrival) / MINUTE).toInt().coerceAtLeast(0)
        return EtaEstimate(eta, window.arrival, late)
    }

    /**
     * 首頁與背景共用：這次行程的預計抵達時間。
     * 不在行程時段內、或這次已經按過「到達」時回傳 null。
     * 路上時間用個人中位數（有 5 筆以上紀錄時）並加上雨天加時。
     */
    fun currentEstimate(trip: Trip, logs: List<TripLog>, progress: CheckInProgress, now: Long): EtaEstimate? {
        val window = currentWindow(TimeCalculator.getTripWindows(trip, logs, now), now) ?: return null
        val from = window.departure - CheckInRules.WINDOW_BEFORE_DEPARTURE_MS
        val to = window.arrival + CheckInRules.WINDOW_AFTER_ARRIVAL_MS
        if (logs.any { it.tripId == trip.id && it.arrivedTime != null && it.arrivedTime in from..to }) return null
        val values = TimeCalculator.getEffectiveTimeValues(trip, logs)
        val travel = values.travelMins + if (trip.isRainyDay) trip.rainBufferMins else 0
        return estimate(window, travel, values.lastMileMins, progress, now)
    }

    /** 會晚到，而且還沒告知過、或比上次告知的又晚了 5 分鐘以上 → 提醒使用者告知對方 */
    fun shouldOfferShare(estimate: EtaEstimate, lastSharedEta: Long?): Boolean =
        estimate.lateMinutes > 0 &&
            (lastSharedEta == null || estimate.etaMillis - lastSharedEta >= RESHARE_THRESHOLD_MS)

    /** 依對象產生訊息；etaText 例如 "08:42" */
    fun message(audience: EtaAudience, etaText: String, lateMinutes: Int, destination: String): String {
        if (lateMinutes <= 0) {
            return when (audience) {
                EtaAudience.TEACHER -> "老師好，我預計 $etaText 到教室。"
                EtaAudience.WORK -> "您好，我預計 $etaText 抵達$destination。"
                EtaAudience.FRIEND -> "我預計 $etaText 到$destination，等等見！"
            }
        }
        return when (audience) {
            EtaAudience.TEACHER -> "老師好，我今天預計 $etaText 到教室，大約晚 $lateMinutes 分鐘，到了會安靜入座。"
            EtaAudience.WORK -> "您好，我預計 $etaText 抵達，大約晚 $lateMinutes 分鐘，到了馬上接手工作。"
            EtaAudience.FRIEND -> "我大概 $etaText 到，會晚 $lateMinutes 分鐘，你們可以先開始！"
        }
    }
}

/**
 * 記錄這次行程「已經告知對方的預計抵達時間」，用來判斷是否又晚了 5 分鐘以上。
 * 以抵達期限當作這次行程的識別，換下一次行程自然重新開始。
 */
object EtaShareStore {
    private const val PREFS_NAME = "eta_share"
    private const val KEY_DEADLINE = "deadline"
    private const val KEY_SHARED_ETA = "sharedEta"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun lastSharedEta(context: Context, deadline: Long): Long? {
        val p = prefs(context)
        if (p.getLong(KEY_DEADLINE, -1L) != deadline) return null
        return p.getLong(KEY_SHARED_ETA, -1L).takeIf { it >= 0 }
    }

    fun markShared(context: Context, deadline: Long, eta: Long) {
        prefs(context).edit().putLong(KEY_DEADLINE, deadline).putLong(KEY_SHARED_ETA, eta).apply()
    }
}
