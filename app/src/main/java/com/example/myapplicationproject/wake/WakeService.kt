package com.example.myapplicationproject.wake

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.*
import androidx.core.app.NotificationCompat
import com.example.myapplicationproject.MainActivity
import com.example.myapplicationproject.R
import kotlinx.coroutines.*

/** One audible alarm at a time. Additional alarms remain durably queued as RINGING. */
class WakeService : Service() {
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var active: String? = null
    private var activeAlarm: WakeAlarm? = null
    private var activeDeadline = Long.MAX_VALUE
    private lateinit var audio: WakeAudio
    private lateinit var vibrator: Vibrator
    private var lock: PowerManager.WakeLock? = null
    private var job: Job? = null
    private var focus: AudioFocusRequest? = null
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    companion object {
        @Volatile var running = false
            private set
        const val CHANNEL = "ontime_wake_v1"
        const val NOTIFICATION = 28001
        fun channels(c: android.content.Context) {
            if(Build.VERSION.SDK_INT >= 26) c.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL,"起床挑戰鬧鐘",NotificationManager.IMPORTANCE_HIGH).apply {
                    description="已接受的起床鬧鐘；音訊由前景服務播放";setSound(null,null);enableVibration(false)
                    lockscreenVisibility=Notification.VISIBILITY_PRIVATE
                })
        }
    }
    override fun onCreate() {
        super.onCreate();running=true;channels(this);audio=WakeAudio(this)
        @Suppress("DEPRECATION")
        vibrator=getSystemService(VIBRATOR_SERVICE) as Vibrator
    }
    override fun onBind(intent: Intent?) = null
    private fun notification(a: WakeAlarm?): Notification {
        val open = PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java)
            .setAction("ontime.OPEN_WAKE").setData(Uri.parse("ontime://ring/${a?.id.orEmpty()}"))
            .putExtra("wake_id",a?.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this,0,Intent(this,WakeService::class.java).setAction("EMERGENCY")
            .putExtra("id",a?.id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=NotificationCompat.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_wake)
            .setContentTitle(a?.name ?: "正在準備起床挑戰")
            .setContentText("點擊開始挑戰；緊急停止會記錄為未完成")
            .setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOngoing(true).setContentIntent(open)
            .addAction(0,"緊急停止",stop)
        if(a!=null)builder.setFullScreenIntent(open,true)
        return builder.build()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The first foreground notification must already point to the real alarm. A placeholder
        // full-screen notification can otherwise open the home page on a locked device.
        val incoming=intent?.getStringExtra("alarm")?.let { runCatching { WakeStore.decode(it) }.getOrNull() }
        val initial=activeAlarm ?: incoming
        if(Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION,notification(initial),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NOTIFICATION,notification(initial))
        if(intent?.action=="EMERGENCY") {
            val id=intent.getStringExtra("id")
            // Release audible effects immediately; database update follows on IO.
            if(id==active || id==null) releaseEffects()
            scope.launch {
                withContext(Dispatchers.IO) { WakeStore(this@WakeService).use { store ->
                    store.list().filter { it.status==WakeStatus.RINGING && (id==null || it.id==id) }.forEach { a ->
                        store.change(a.id) { if(it.status==WakeStatus.RINGING) it.copy(status=WakeStatus.EMERGENCY,finishedAt=System.currentTimeMillis()) else it }
                    }
                } }
                active=null
            }
        }
        if(job?.isActive!=true) job=scope.launch {
            while(isActive) {
                val next=withContext(Dispatchers.IO) { WakeStore(this@WakeService).use { store ->
                    val now=System.currentTimeMillis()
                    active?.takeIf { SystemClock.elapsedRealtime()>=activeDeadline }?.let { id ->
                        store.change(id) { if(it.status==WakeStatus.RINGING)it.copy(status=WakeStatus.TIMED_OUT,finishedAt=now) else it }
                    }
                    store.list().filter { it.status==WakeStatus.RINGING && it.startedAt>0 && now-it.startedAt>=WakeRules.MAX_RING_MS }.forEach { a ->
                        store.change(a.id) { it.copy(status=WakeStatus.TIMED_OUT,finishedAt=now) }
                    }
                    store.list().filter { it.status==WakeStatus.RINGING }.minByOrNull { it.triggerAt }?.let { a ->
                        if(a.startedAt==0L) store.change(a.id) { it.copy(startedAt=now) } else a
                    }
                } }
                if(next==null) { releaseEffects();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();break }
                if(active!=next.id) {
                    releaseEffects();active=next.id;activeAlarm=next
                    activeDeadline=SystemClock.elapsedRealtime()+(WakeRules.MAX_RING_MS-(System.currentTimeMillis()-next.startedAt).coerceAtLeast(0)).coerceIn(0,WakeRules.MAX_RING_MS)
                    lock=(getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"OnTime:Wake").apply { acquire(WakeRules.MAX_RING_MS+5000) }
                    if(Build.VERSION.SDK_INT >= 26) {
                        focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                            .setOnAudioFocusChangeListener { change ->
                                if(change==AudioManager.AUDIOFOCUS_LOSS) {
                                    audio.stop();vibrator.cancel()
                                    scope.launch(Dispatchers.IO) { WakeStore(this@WakeService).use { store -> store.change(next.id) {
                                        if(it.status==WakeStatus.RINGING) it.copy(status=WakeStatus.INTERRUPTED,finishedAt=System.currentTimeMillis()) else it
                                    } } }
                                }
                            }.build()
                        audioManager.requestAudioFocus(requireNotNull(focus))
                    }
                    if(!audio.play(next.tone,true)) {
                        withContext(Dispatchers.IO) { WakeStore(this@WakeService).use { store -> store.change(next.id) {
                            if(it.status==WakeStatus.RINGING)it.copy(status=WakeStatus.INTERRUPTED,finishedAt=System.currentTimeMillis()) else it
                        } } }
                        continue
                    }
                    if(next.vibrate) {
                        val pattern=longArrayOf(0,350,650)
                        if(Build.VERSION.SDK_INT>=33) vibrator.vibrate(VibrationEffect.createWaveform(pattern,0),
                            VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build())
                        else if(Build.VERSION.SDK_INT>=26) {
                            @Suppress("DEPRECATION")
                            vibrator.vibrate(VibrationEffect.createWaveform(pattern,0),AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                        } else {
                            @Suppress("DEPRECATION")
                            vibrator.vibrate(pattern,0,AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                        }
                    }
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION,notification(next))
                }
                delay(250)
            }
        }
        return START_NOT_STICKY
    }
    private fun releaseEffects() {
        audio.stop();vibrator.cancel();lock?.let { if(it.isHeld)it.release() };lock=null
        if(Build.VERSION.SDK_INT>=26) focus?.let { audioManager.abandonAudioFocusRequest(it) }
        focus=null
        activeAlarm=null
    }
    override fun onDestroy() { running=false;releaseEffects();scope.cancel();super.onDestroy() }
    override fun onTaskRemoved(rootIntent: Intent?) { /* Notification retains challenge and emergency actions. */ }
}
