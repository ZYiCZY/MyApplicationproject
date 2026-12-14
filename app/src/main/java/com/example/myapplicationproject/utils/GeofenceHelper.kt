package com.example.myapplicationproject.utils

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.models.Trip
import com.example.myapplicationproject.receiver.GeofenceReceiver
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices

/**
 * M3 定位圍欄（Geofencing）設定與註冊。
 *
 * - 使用 Google Play 服務的 GeofencingClient，**不需要 API 金鑰、不會呼叫任何付費 API**。
 * - 住處座標只存在這支手機的 SharedPreferences；目的地座標存在 Trip 資料表。
 * - 圍欄在重新開機、重新安裝、清除 Play 服務資料後會消失，
 *   所以開 App、開機、儲存行程、修改位置時都會呼叫 sync() 重新註冊。
 */
object GeofenceHelper {
    private const val TAG = "GeofenceHelper"
    private const val PREFS_NAME = "geofence_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_HOME_LAT = "homeLat"
    private const val KEY_HOME_LNG = "homeLng"

    const val HOME_ID = "home"
    const val DESTINATION_ID = "destination"
    const val HOME_RADIUS_M = 150f
    const val DESTINATION_RADIUS_M = 200f
    private const val REQUEST_CODE = 2001
    const val ACTION_GEOFENCE_EVENT = "com.example.myapplicationproject.ACTION_GEOFENCE_EVENT"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context) = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** 住處座標；尚未設定回傳 null */
    fun getHome(context: Context): Pair<Double, Double>? {
        val p = prefs(context)
        if (!p.contains(KEY_HOME_LAT)) return null
        return Pair(
            java.lang.Double.longBitsToDouble(p.getLong(KEY_HOME_LAT, 0L)),
            java.lang.Double.longBitsToDouble(p.getLong(KEY_HOME_LNG, 0L))
        )
    }

    fun setHome(context: Context, lat: Double, lng: Double) {
        prefs(context).edit()
            .putLong(KEY_HOME_LAT, java.lang.Double.doubleToRawLongBits(lat))
            .putLong(KEY_HOME_LNG, java.lang.Double.doubleToRawLongBits(lng))
            .apply()
    }

    fun hasForegroundPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Android 10 以上，App 不在畫面上時要觸發圍欄，需要「一律允許」位置權限 */
    fun hasBackgroundPermission(context: Context) =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, GeofenceReceiver::class.java).setAction(ACTION_GEOFENCE_EVENT)
        // Play 服務要把觸發的圍欄資料填進這個 Intent，所以必須是 MUTABLE
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context.applicationContext, REQUEST_CODE, intent, flags)
    }

    /** 從資料庫讀出目前行程再同步。會讀資料庫，請在背景執行緒呼叫。 */
    fun syncFromDb(context: Context) {
        sync(context, DatabaseHelper(context.applicationContext).getTrips().firstOrNull())
    }

    /**
     * 依目前設定註冊或移除圍欄。
     * 條件不足（未開啟、沒權限、沒住處、沒行程）時一律移除，不會留下舊圍欄。
     */
    @SuppressLint("MissingPermission") // 下方已明確檢查 ACCESS_FINE_LOCATION 與背景權限
    fun sync(context: Context, trip: Trip?) {
        val client = LocationServices.getGeofencingClient(context.applicationContext)
        val home = getHome(context)
        val ready = isEnabled(context) && trip != null && home != null &&
            hasForegroundPermission(context) && hasBackgroundPermission(context)
        if (!ready) {
            client.removeGeofences(pendingIntent(context))
            return
        }
        val geofences = listOf(
            Geofence.Builder()
                .setRequestId(HOME_ID)
                .setCircularRegion(home!!.first, home.second, HOME_RADIUS_M)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                // 離開 = 出門；回到住處 = 回家拿東西，清掉自動記錄的出門時間
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT or Geofence.GEOFENCE_TRANSITION_ENTER)
                .build(),
            Geofence.Builder()
                .setRequestId(DESTINATION_ID)
                .setCircularRegion(trip!!.latitude, trip.longitude, DESTINATION_RADIUS_M)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                // 只用到「進入」，但也要訂閱「離開」：實測發現只訂閱 ENTER 時，
                // Play 服務不會更新「已離開」狀態，下次再進入會被當成「已在範圍內」而不觸發。
                // GeofenceReceiver 收到目的地的 EXIT 會直接忽略。
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                .build()
        )
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(0) // 註冊當下人在哪裡不觸發，只記錄之後的進出
            .addGeofences(geofences)
            .build()
        client.addGeofences(request, pendingIntent(context))
            .addOnSuccessListener { Log.i(TAG, "geofences registered") }
            .addOnFailureListener { Log.w(TAG, "geofence registration failed", it) }
    }
}
