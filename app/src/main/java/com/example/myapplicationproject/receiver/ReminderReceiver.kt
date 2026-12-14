package com.example.myapplicationproject.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.myapplicationproject.DepartureActivity
import com.example.myapplicationproject.R
import com.example.myapplicationproject.utils.TripScheduler
import java.util.concurrent.Executors

/**
 * 【靜態註冊】ReminderReceiver（在 AndroidManifest.xml 註冊）
 * 接收 AlarmManager 到時間發出的行程提醒：
 * - 1001 前一晚 21:00 必帶物品提醒 → 一般通知
 * - 1002 出門提醒、1003 延後 5 分鐘、1998 測試 → 全螢幕「現在起身」畫面（DepartureActivity）
 * 正式提醒響完後自動排下一次；延後與測試提醒不重排。（期末報告用）
 */
class ReminderReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL_ID = "ontime_alerts"
        const val DEPARTURE_CHANNEL_ID = "departure_channel"
        const val DEPARTURE_NOTIFICATION_ID = 3002

        /** 建立通知頻道；MainActivity 啟動時與收到提醒時都會呼叫，重複建立不會出錯。 */
        fun createNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "準時出門提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "前一晚必帶物品提醒"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 250, 250, 250)
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(DEPARTURE_CHANNEL_ID, "現在起身（出門提醒）", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "出門時間到時的全螢幕提醒，使用鬧鐘鈴聲"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 500, 250, 500)
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                }
            )
        }
    }

    private val executor = Executors.newSingleThreadExecutor()

    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("EXTRA_TITLE") ?: "準時出門助手提醒"
        val message = intent.getStringExtra("EXTRA_MESSAGE") ?: "您預設的行程提醒時間已到！"
        val tripId = intent.getStringExtra("EXTRA_TRIP_ID") ?: ""
        val requestCode = intent.getIntExtra("EXTRA_REQUEST_CODE", 0)
        val isSnooze = intent.getBooleanExtra("EXTRA_IS_SNOOZE", false)
        val isTest = intent.getBooleanExtra("EXTRA_IS_TEST", false)

        createNotificationChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java)

        val isDeparture = isSnooze || requestCode in setOf(
            TripScheduler.REQUEST_CODE_DEPARTURE,
            TripScheduler.REQUEST_CODE_SNOOZE,
            TripScheduler.REQUEST_CODE_TEST_DEPARTURE
        )

        if (isDeparture) {
            showDeparture(context, manager, tripId, isSnooze, isTest)
        } else {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVibrate(longArrayOf(0, 250, 250, 250))
                .setAutoCancel(true)
            val notificationId = if (tripId.isNotEmpty()) tripId.hashCode() else System.currentTimeMillis().toInt()
            manager.notify(notificationId, builder.build())
        }

        // 正式提醒響完後排下一次；延後與測試提醒不重排，避免打亂排程
        if (!isTest && !isSnooze) {
            val pendingResult = goAsync()
            executor.execute {
                try {
                    TripScheduler.rescheduleCurrentTrip(context)
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    private fun showDeparture(
        context: Context,
        manager: NotificationManager,
        tripId: String,
        isSnooze: Boolean,
        isTest: Boolean
    ) {
        val screen = Intent(context, DepartureActivity::class.java).apply {
            putExtra(DepartureActivity.EXTRA_TRIP_ID, tripId)
            putExtra(DepartureActivity.EXTRA_IS_SNOOZE, isSnooze)
            putExtra(DepartureActivity.EXTRA_IS_TEST, isTest)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = PendingIntent.getActivity(
            context, TripScheduler.REQUEST_CODE_DEPARTURE, screen,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Android 14 以上可能被系統收回全螢幕權限；沒有權限時改發一般高優先通知，點擊一樣開起身畫面
        val canFullScreen = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            manager.canUseFullScreenIntent()

        val builder = NotificationCompat.Builder(context, DEPARTURE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wake)
            .setContentTitle("現在起身，準備出門")
            .setContentText("點開確認已起身")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pending)
            .setAutoCancel(true)
        if (canFullScreen) builder.setFullScreenIntent(pending, true)
        manager.notify(DEPARTURE_NOTIFICATION_ID, builder.build())
    }
}
