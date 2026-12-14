package com.example.myapplicationproject.wake

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import com.example.myapplicationproject.MainActivity
import com.example.myapplicationproject.utils.TripScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object WakeScheduler {
    private fun manager(c: Context) = c.getSystemService(AlarmManager::class.java)
    fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || manager(c).canScheduleExactAlarms()
    private fun pending(c: Context, id: String, flags: Int): PendingIntent? = PendingIntent.getBroadcast(c,0,
        Intent(c,WakeReceiver::class.java).setAction("ontime.WAKE").setData(Uri.parse("ontime://wake/$id")).putExtra("id",id),
        flags or PendingIntent.FLAG_IMMUTABLE)
    fun schedule(c: Context, a: WakeAlarm, at: Long = a.triggerAt): Boolean {
        if(!exact(c) || !NotificationManagerCompat.from(c).areNotificationsEnabled() || at <= System.currentTimeMillis()) return false
        val show = PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        return try {
            manager(c).setAlarmClock(AlarmManager.AlarmClockInfo(at,show),
                requireNotNull(pending(c,a.id,PendingIntent.FLAG_UPDATE_CURRENT)))
            true
        } catch(_: SecurityException) { false }
    }
    fun cancel(c: Context, id: String) { pending(c,id,PendingIntent.FLAG_NO_CREATE)?.let { manager(c).cancel(it);it.cancel() } }
    fun restore(c: Context, afterBoot: Boolean = false) {
        WakeStore(c).use { store ->
            val now = System.currentTimeMillis()
            store.list().forEach { a ->
                if((afterBoot || !WakeService.running) && a.status == WakeStatus.RINGING) store.change(a.id) { it.copy(status=WakeStatus.INTERRUPTED,finishedAt=now) }
                if(a.status in setOf(WakeStatus.ACCEPTED,WakeStatus.SCHEDULED)) {
                    if(now-a.triggerAt >= WakeRules.MAX_RING_MS) store.change(a.id) { it.copy(status=WakeStatus.MISSED,finishedAt=now) }
                    else {
                        val ok = schedule(c,a,if(a.triggerAt<=now)now+1000 else a.triggerAt)
                        store.change(a.id) { if(it.status in setOf(WakeStatus.ACCEPTED,WakeStatus.SCHEDULED))
                            it.copy(status=if(ok)WakeStatus.SCHEDULED else WakeStatus.ACCEPTED) else it }
                    }
                }
            }
        }
    }
}

/**
 * 【靜態註冊】WakeReceiver（在 AndroidManifest.xml 註冊）
 * 接收廣播：
 * 1. ontime.WAKE：AlarmManager 到時間發出的好友叫醒鬧鐘 → 啟動前景響鈴服務 WakeService
 * 2. BOOT_COMPLETED、MY_PACKAGE_REPLACED：開機或 App 更新後，重新排程鬧鐘
 * 3. TIME_SET、TIMEZONE_CHANGED：使用者改了手機時間或時區，重新計算並排程
 * 4. SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED：「鬧鐘與提醒」權限被開啟，改用精確時間重排
 * 第 2～4 類同時重排好友鬧鐘與行程的前一晚／出門提醒，使用者不必再回 App 按儲存。（期末報告用）
 */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob()+Dispatchers.IO).launch {
            try {
                if(intent.action == "ontime.WAKE") {
                    val id = intent.getStringExtra("id") ?: return@launch
                    var claimed = false
                    WakeStore(context).use { store ->
                        val claimedAlarm=store.change(id) { a ->
                            if(WakeRules.canStart(a,System.currentTimeMillis())) {
                                claimed=true; a.copy(status=WakeStatus.RINGING)
                            } else a
                        }
                        if(claimed) try {
                            ContextCompat.startForegroundService(context,Intent(context,WakeService::class.java)
                                .putExtra("alarm",claimedAlarm?.let { WakeStore.encode(it) }))
                        } catch(_: RuntimeException) {
                            store.change(id) { it.copy(status=WakeStatus.INTERRUPTED,finishedAt=System.currentTimeMillis()) }
                        }
                    }
                } else if(intent.action in setOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,
                    Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)) {
                    // Boot never starts a media service: only future accepted alarms are restored.
                    WakeScheduler.restore(context,intent.action==Intent.ACTION_BOOT_COMPLETED)
                    // 行程的前一晚／出門提醒也要依新的時間、時區或權限重新排程
                    try { TripScheduler.rescheduleCurrentTrip(context) } catch(_: Exception) { }
                    // M3：開機、更新 App 後重新註冊定位圍欄
                    try { com.example.myapplicationproject.utils.GeofenceHelper.syncFromDb(context) } catch(_: Exception) { }
                }
            } finally { pending.finish() }
        }
    }
}
