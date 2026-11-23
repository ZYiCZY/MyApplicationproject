package com.example.myapplicationproject.receiver

import android.R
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
import com.example.myapplicationproject.WakeUpActivity
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.utils.TripScheduler
import java.util.concurrent.Executors

// 【準時出門助手】背景提醒接收器
class ReminderReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL_ID = "ontime_alerts"
        const val WAKE_UP_CHANNEL_ID = "wake_up_channel"

        fun createNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

                val defaultChannel = NotificationChannel(
                    CHANNEL_ID,
                    "準時出門提醒",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "用於發送前一晚必帶物品與出門提醒"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 250, 250, 250)
                }
                notificationManager.createNotificationChannel(defaultChannel)

                val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()

                val wakeUpChannel = NotificationChannel(
                    WAKE_UP_CHANNEL_ID,
                    "起身全螢幕提醒",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "用於發送出門時的全螢幕起身信號"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 500, 250, 500)
                    setSound(alarmSound, audioAttributes)
                }
                notificationManager.createNotificationChannel(wakeUpChannel)
            }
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

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val isWakeUpAlert = (requestCode == TripScheduler.REQUEST_CODE_DEPARTURE ||
                requestCode == TripScheduler.REQUEST_CODE_SNOOZE ||
                requestCode == TripScheduler.REQUEST_CODE_TEST_WAKEUP ||
                isSnooze)

        createNotificationChannels(context)

        if (isWakeUpAlert) {
            val fullScreenIntent = Intent(context, WakeUpActivity::class.java).apply {
                putExtra("EXTRA_TRIP_ID", tripId)
                putExtra("EXTRA_IS_SNOOZE", isSnooze)
                putExtra("EXTRA_IS_TEST", isTest)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }

            val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val fullScreenPendingIntent = PendingIntent.getActivity(
                context,
                if (requestCode != 0) requestCode else 1002,
                fullScreenIntent,
                pendingIntentFlags
            )

            val canUseFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                notificationManager.canUseFullScreenIntent()
            } else {
                true
            }

            val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)

            val builder = NotificationCompat.Builder(context, WAKE_UP_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setSound(alarmSound)
                .setVibrate(longArrayOf(0, 500, 250, 500))
                .setContentIntent(fullScreenPendingIntent)
                .setAutoCancel(true)

            if (canUseFullScreen) {
                builder.setFullScreenIntent(fullScreenPendingIntent, true)
            }

            val notificationId = if (tripId.isNotEmpty()) (tripId + "_wakeup").hashCode() else System.currentTimeMillis().toInt()
            notificationManager.notify(notificationId, builder.build())
        } else {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVibrate(longArrayOf(0, 250, 250, 250))
                .setAutoCancel(true)

            val notificationId = if (tripId.isNotEmpty()) tripId.hashCode() else System.currentTimeMillis().toInt()
            notificationManager.notify(notificationId, builder.build())
        }

        // 延後提醒 (1003) 與測試提醒 (1998/1999) 不會觸發自動重新排程
        val shouldReschedule = !isTest && !isSnooze &&
                requestCode != TripScheduler.REQUEST_CODE_SNOOZE &&
                requestCode != TripScheduler.REQUEST_CODE_TEST_WAKEUP

        if (shouldReschedule) {
            val pendingResult = goAsync()
            executor.execute {
                try {
                    val dbHelper = DatabaseHelper(context)
                    val trips = dbHelper.getTrips()
                    if (trips.isNotEmpty()) {
                        val trip = trips.first()
                        TripScheduler.scheduleTripReminders(context, trip)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
