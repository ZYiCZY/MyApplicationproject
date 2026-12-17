package com.example.myapplicationproject.receiver

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.myapplicationproject.MainActivity
import com.example.myapplicationproject.R
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.utils.CheckInRules
import com.example.myapplicationproject.utils.CheckInStore
import com.example.myapplicationproject.utils.EtaRules
import com.example.myapplicationproject.utils.EtaShareStore
import com.example.myapplicationproject.utils.GeofenceHelper
import com.example.myapplicationproject.utils.TimeCalculator
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 【靜態註冊】GeofenceReceiver（在 AndroidManifest.xml 註冊，exported=false）
 * 接收廣播：Google Play 服務的定位圍欄事件（由 GeofenceHelper 註冊的 PendingIntent 觸發）
 * - 離開住處範圍 → 自動記錄「2. 出門」；若預計會晚到，通知裡提醒告知對方（S1）
 * - 回到住處範圍 → 清掉自動記錄的出門時間（回家拿東西）
 * - 進入目的地範圍 → 自動記錄「3. 抵達目的地附近」，並通知使用者到座位後按「4. 到達」
 * 只在行程前後的時段才記錄；App 沒開也會收到。資料庫讀取在背景執行緒（goAsync）。（期末報告用）
 */
class GeofenceReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "GeofenceReceiver"
        const val NOTIFICATION_ID = 3003
    }

    private val executor = Executors.newSingleThreadExecutor()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != GeofenceHelper.ACTION_GEOFENCE_EVENT) return
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            Log.w(TAG, "geofence error: " + GeofenceStatusCodes.getStatusCodeString(event.errorCode))
            return
        }
        val transition = event.geofenceTransition
        val ids = event.triggeringGeofences?.map { it.requestId } ?: emptyList()
        val now = event.triggeringLocation?.time?.takeIf { it > 0 } ?: System.currentTimeMillis()

        val pending = goAsync()
        executor.execute {
            try {
                handle(context.applicationContext, transition, ids, now)
            } catch (e: Exception) {
                Log.w(TAG, "geofence handling failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handle(context: Context, transition: Int, ids: List<String>, now: Long) {
        val db = DatabaseHelper(context)
        val trip = db.getTrips().firstOrNull() ?: return
        val logs = db.getTripLogsByTripId(trip.id)
        val inWindow = CheckInRules.isWithinTripWindow(now, TimeCalculator.getTripWindows(trip, logs, now))

        if (GeofenceHelper.HOME_ID in ids) {
            when (transition) {
                Geofence.GEOFENCE_TRANSITION_EXIT -> {
                    val saved = CheckInStore.update(context, now) { CheckInRules.onLeaveHome(it, trip.id, now, inWindow) }
                    if (saved != null) {
                        // S1：出門時已經算得出會晚到，就在同一則通知提醒使用者告知對方（不自動傳送）
                        val estimate = EtaRules.currentEstimate(trip, logs, saved, now)
                        if (estimate != null &&
                            EtaRules.shouldOfferShare(estimate, EtaShareStore.lastSharedEta(context, estimate.deadlineMillis))
                        ) {
                            notify(
                                context,
                                "已自動記錄出門 ${hhmm(now)}，預計 ${hhmm(estimate.etaMillis)} 到（晚 ${estimate.lateMinutes} 分鐘）",
                                "點這裡選擇告訴老師、公司或朋友。會先讓你看過訊息，確認後才傳送。"
                            )
                        } else {
                            notify(context, "已自動記錄出門 ${hhmm(now)}", "路上時間開始計算。到目的地附近時也會自動記錄。")
                        }
                    }
                }
                Geofence.GEOFENCE_TRANSITION_ENTER -> {
                    val saved = CheckInStore.update(context, now) { CheckInRules.onReturnHome(it) }
                    if (saved != null) notify(context, "回到住處了", "剛才的出門時間已取消，下次離開時重新記錄。")
                }
            }
        }
        if (GeofenceHelper.DESTINATION_ID in ids && transition == Geofence.GEOFENCE_TRANSITION_ENTER) {
            val saved = CheckInStore.update(context, now) { CheckInRules.onEnterDestination(it, trip.id, now, inWindow) }
            if (saved != null) {
                notify(context, "已到 ${trip.destinationName} 附近 ${hhmm(now)}", "走到教室或座位後，打開 App 按「4. 到達目的地」。")
            }
        }
    }

    private fun hhmm(millis: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

    private fun notify(context: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ReminderReceiver.createNotificationChannels(context)
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, ReminderReceiver.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wake)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "notification not allowed", e)
        }
    }
}
