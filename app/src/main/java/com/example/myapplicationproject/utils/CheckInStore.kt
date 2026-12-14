package com.example.myapplicationproject.utils

import android.content.Context
import android.content.SharedPreferences

/**
 * 進行中的打卡進度存在 SharedPreferences。
 * 首頁按鈕與定位圍欄的 GeofenceReceiver（背景）都會讀寫，所以一律透過 update() 加鎖，
 * 並用 commit() 同步寫入，避免兩邊同時改時互相覆蓋。
 */
object CheckInStore {
    const val PREFS_NAME = "checkin_progress"

    private const val KEY_TRIP_ID = "tripId"
    private const val KEY_START_PREP = "startPrep"
    private const val KEY_LEFT_HOME = "leftHome"
    private const val KEY_LEFT_HOME_AUTO = "leftHomeAuto"
    private const val KEY_PARKED = "parked"
    private const val KEY_PARKED_AUTO = "parkedAuto"

    private val lock = Any()

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 讀取目前進度；超過 16 小時沒完成的舊進度會自動清掉。 */
    fun load(context: Context, now: Long = System.currentTimeMillis()): CheckInProgress = synchronized(lock) {
        val p = read(prefs(context))
        if (CheckInRules.isStale(p, now)) {
            prefs(context).edit().clear().commit()
            CheckInProgress()
        } else p
    }

    /**
     * 讀出 → 交給 transform 修改 → 寫回。transform 回傳 null 表示不改。
     * 回傳寫入後的進度；沒有改變則回傳 null。
     */
    fun update(
        context: Context,
        now: Long = System.currentTimeMillis(),
        transform: (CheckInProgress) -> CheckInProgress?
    ): CheckInProgress? = synchronized(lock) {
        val current = load(context, now)
        val next = transform(current) ?: return@synchronized null
        write(prefs(context), next)
        next
    }

    fun clear(context: Context) = synchronized(lock) { prefs(context).edit().clear().commit() }

    private fun read(sp: SharedPreferences) = CheckInProgress(
        tripId = sp.getString(KEY_TRIP_ID, "") ?: "",
        startPrep = sp.getLong(KEY_START_PREP, -1L).takeIf { it >= 0 },
        leftHome = sp.getLong(KEY_LEFT_HOME, -1L).takeIf { it >= 0 },
        leftHomeAuto = sp.getBoolean(KEY_LEFT_HOME_AUTO, false),
        parked = sp.getLong(KEY_PARKED, -1L).takeIf { it >= 0 },
        parkedAuto = sp.getBoolean(KEY_PARKED_AUTO, false)
    )

    private fun write(sp: SharedPreferences, p: CheckInProgress) {
        sp.edit().apply {
            putString(KEY_TRIP_ID, p.tripId)
            putLong(KEY_START_PREP, p.startPrep ?: -1L)
            putLong(KEY_LEFT_HOME, p.leftHome ?: -1L)
            putBoolean(KEY_LEFT_HOME_AUTO, p.leftHomeAuto)
            putLong(KEY_PARKED, p.parked ?: -1L)
            putBoolean(KEY_PARKED_AUTO, p.parkedAuto)
        }.commit()
    }
}
