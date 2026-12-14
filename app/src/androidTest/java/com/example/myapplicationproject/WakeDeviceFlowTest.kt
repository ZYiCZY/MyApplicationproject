package com.example.myapplicationproject

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.Looper
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.example.myapplicationproject.wake.*
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.UUID

/** Real AlarmManager, actual UI callbacks, real audio service, no mock transport or clock. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class WakeDeviceFlowTest {
    companion object {
        @AfterClass @JvmStatic fun cancelOnlyGeneratedTestReminders() {
            val context=InstrumentationRegistry.getInstrumentation().targetContext
            WakeStore(context).use { store ->
                store.list().filter { it.id.startsWith("device-test:") || it.name in setOf("實機鎖屏數學測試","好友邀請實機測試") }.forEach { alarm ->
                    WakeScheduler.cancel(context,alarm.id)
                    store.change(alarm.id) { if(it.status in setOf(WakeStatus.SCHEDULED,WakeStatus.ACCEPTED,WakeStatus.INVITED))it.copy(status=WakeStatus.CANCELLED,finishedAt=System.currentTimeMillis()) else it }
                }
            }
            com.example.myapplicationproject.utils.ReminderManager.cancelReminder(context,29999)
            com.example.myapplicationproject.utils.TripScheduler.cancelTripReminders(context)
        }
    }
    private val i get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=i.targetContext
    private val files get()=File(c.getExternalFilesDir(null),"ontime-device-evidence").apply { mkdirs() }
    private val owned=mutableListOf<String>()
    private fun note(message: String) {
        File(files,"device-checks.txt").appendText(message+"\n")
        i.sendStatus(0,Bundle().apply { putString("stream","\nOnTime: $message\n") })
    }
    private fun shell(command: String)=ParcelFileDescriptor.AutoCloseInputStream(i.uiAutomation.executeShellCommand(command))
        .bufferedReader().use { it.readText() }
    private fun until(label: String,timeout: Long=8000,condition: ()->Boolean) {
        val end=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end) { if(condition())return;Thread.sleep(100) }
        fail("Timed out: $label")
    }
    private fun activity(): MainActivity {
        var a: MainActivity?=null
        val find={ a=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() }
        if(Looper.myLooper()==Looper.getMainLooper())find() else i.runOnMainSync { find() }
        return requireNotNull(a) { "MainActivity is not resumed" }
    }
    private fun launch(id: String?=null) {
        var alreadyShowing=false
        i.runOnMainSync {
            val current=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull()
            val fragment=current?.supportFragmentManager?.findFragmentById(R.id.detailContainer)
            alreadyShowing=current!=null && (id==null || (fragment is WakeRingFragment && fragment.arguments?.getString("id")==id))
        }
        if(alreadyShowing) { i.waitForIdleSync();Thread.sleep(350);return }
        val intent=Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if(id!=null)intent.putExtra("wake_id",id)
        i.runOnMainSync { c.startActivity(intent) }
        i.waitForIdleSync()
        until("MainActivity resumed") { runCatching { activity() }.isSuccess }
        Thread.sleep(450)
    }
    private fun click(id: Int) { i.runOnMainSync { assertTrue(requireNotNull(activityView<View>(id)).performClick()) };Thread.sleep(200) }
    private fun confirmDialog(expected: String?=null) {
        val button=onView(withId(android.R.id.button1)).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
        if(expected!=null)button.check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.withText(expected)))
        button.perform(click())
        Thread.sleep(500)
        // Some OEM floating-window configurations acknowledge injected input without dismissing
        // the dialog. If still present, exercise that same real button's click callback explicitly.
        var fallback=false
        i.runOnMainSync {
            val remaining=android.view.inspector.WindowInspector.getGlobalWindowViews().asReversed()
                .mapNotNull { it.findViewById<Button>(android.R.id.button1) }
                .firstOrNull { it.isShown && it.windowVisibility==View.VISIBLE && (expected==null || it.text.toString()==expected) }
            if(remaining!=null) { fallback=true;remaining.performClick() }
        }
        if(fallback)note("INFO OEM injected dialog tap was not delivered; real dialog button callback used")
    }
    private fun <T: View> activityView(id: Int): T? = activity().findViewById(id)
    private fun capture(name: String) {
        i.waitForIdleSync();Thread.sleep(250)
        // A real screenshot of the app window excludes unrelated floating app windows and notifications.
        val bitmap=requireNotNull(i.uiAutomation.takeScreenshot(activity().window))
        File(files,"$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }
    private fun get(id: String)=WakeStore(c).use { requireNotNull(it.get(id)) }
    private fun playing(): Boolean {
        // Public playback configurations work across OEMs; dumpsys text is not a stable API.
        return c.getSystemService(android.media.AudioManager::class.java).activePlaybackConfigurations
            .any { it.audioAttributes.usage==android.media.AudioAttributes.USAGE_ALARM }
    }
    private fun vibrates(): Boolean = shell("dumpsys vibrator_manager").lineSequence()
        .any { it.contains(c.packageName) && (it.contains("RUNNING") || it.contains("status=running",true)) }
    private fun scheduled(kind: WakeKind,name: String,delay: Long=2000): WakeAlarm {
        val a=WakeAlarm("device-test:"+UUID.randomUUID(),WakeStore.SELF,WakeStore.SELF,
            System.currentTimeMillis()+delay,"Asia/Taipei",name,"早餐等你，一起準時出發！","gentle",true,
            kind,WakeDifficulty.EASY,3,false,42,status=WakeStatus.SCHEDULED)
        WakeStore(c).use { it.insert(a) };owned.add(a.id)
        assertTrue("Exact scheduling unavailable",WakeScheduler.schedule(c,a))
        return a
    }
    private fun awaitRing(a: WakeAlarm) {
        until("alarm ${a.name} rings",80_000) { get(a.id).status==WakeStatus.RINGING && get(a.id).startedAt>0 }
        assertTrue(WakeService.running)
        until("actual MediaPlayer starts") { playing() }
        note("PASS ${a.name}: AlarmManager→receiver→foreground service; platform reports active USAGE_ALARM playback")
    }
    private fun solve(id: String,snapshot: String?=null,requireUnlockAfter: Boolean=true) {
        launch(id)
        until("challenge view") { runCatching { activityView<View>(R.id.wakePrompt)!=null }.getOrDefault(false) }
        if(snapshot!=null)capture(snapshot)
        while(get(id).status==WakeStatus.RINGING) {
            val a=get(id)
            when(WakeRules.kind(a)) {
                WakeKind.MATH -> {
                    val answer=WakeRules.math(a.seed,a.round,a.difficulty).answer
                    i.runOnMainSync { activityView<EditText>(R.id.wakeAnswer)?.setText(answer.toString()) }
                    click(R.id.wakeSubmit)
                }
                WakeKind.COLOR -> {
                    val q=WakeRules.color(a.seed,a.round,a.difficulty)
                    i.runOnMainSync { (activityView<LinearLayout>(R.id.wakeGame)?.getChildAt(q.answer) as Button).performClick() }
                }
                WakeKind.MEMORY -> {
                    val board=WakeRules.board(a)
                    val pair=board.indices.filter { it !in a.matched }.groupBy { board[it] }.values.first()
                    fun card(index: Int) {
                        i.runOnMainSync {
                            val row=activityView<LinearLayout>(R.id.wakeGame)?.getChildAt(index/3) as LinearLayout
                            (row.getChildAt(index%3) as Button).performClick()
                        }
                    }
                    card(pair[0]);until("first card") { get(id).first==pair[0] }
                    Thread.sleep(400);card(pair[1])
                }
                else -> error("Mixed should resolve")
            }
            until("progress persists") { get(id).round>a.round || get(id).matched.size>a.matched.size || get(id).status!=WakeStatus.RINGING }
            Thread.sleep(400)
        }
        assertEquals(WakeStatus.COMPLETED,get(id).status)
        until("service stops after completion") { !WakeService.running }
        until("actual alarm audio stops") { !playing() }
        note("PASS ${get(id).name}: actual challenge UI completed; COMPLETED persisted; service and audio stopped")
        val keyguard=c.getSystemService(android.app.KeyguardManager::class.java)
        if(requireUnlockAfter && keyguard.isKeyguardLocked) {
            note("ACTION_REQUIRED_UNLOCK: please unlock your phone to continue result/navigation checks")
            until("user unlock after lock-screen test",120_000) { !keyguard.isKeyguardLocked }
            launch()
        }
    }
    @After fun stopOnlyThisTestsAlarms() {
        owned.forEach { id ->
            WakeScheduler.cancel(c,id)
            if(get(id).status==WakeStatus.RINGING) c.startService(Intent(c,WakeService::class.java).setAction("EMERGENCY").putExtra("id",id))
            WakeStore(c).use { store -> store.change(id) { if(it.status in setOf(WakeStatus.INVITED,WakeStatus.ACCEPTED,WakeStatus.SCHEDULED))it.copy(status=WakeStatus.CANCELLED,finishedAt=System.currentTimeMillis()) else it } }
        }
        shell("input keyevent 224")
    }
    @Test fun z_settingsPreviewAndOneMinuteScreenOffMath() {
        launch()
        i.runOnMainSync { (activity() as MainActivity).closeDetailFragment();activityView<BottomNavigationView>(R.id.bottomNavigation)?.selectedItemId=R.id.nav_home }
        capture("01_新版首頁_深色")
        i.runOnMainSync { activityView<BottomNavigationView>(R.id.bottomNavigation)?.selectedItemId=R.id.nav_wake }
        Thread.sleep(600);capture("02_好友叫醒")
        assertTrue(WakeScheduler.exact(c))
        click(R.id.wakeCreateSelf)
        capture("03_好友鬧鐘設定")
        onView(withId(R.id.wakePreview)).perform(scrollTo(),click())
        until("preview sound plays") { playing() }
        capture("04_鈴聲選擇與試聽")
        click(R.id.wakePreviewStop);until("preview stops") { !playing() }
        note("PASS ringtone preview and stop: own audio playback starts/stops")
        onView(withId(R.id.wakeName)).perform(scrollTo(),replaceText("實機鎖屏數學測試"),closeSoftKeyboard())
        onView(withId(R.id.wakeMessage)).perform(replaceText("早餐等你，一起準時出發！"),closeSoftKeyboard())
        onView(withId(R.id.wakeSoon)).perform(scrollTo(),click())
        onView(withId(R.id.wakeSave)).perform(scrollTo(),click())
        confirmDialog()
        var a: WakeAlarm?=null
        until("UI creates scheduled alarm") {
            a=WakeStore(c).use { it.list().firstOrNull { row -> row.name=="實機鎖屏數學測試" && row.status==WakeStatus.SCHEDULED } };a!=null
        }
        val alarm=requireNotNull(a);owned.add(alarm.id);capture("05_排程確認")
        shell("input keyevent 3");shell("input keyevent 223")
        note("START one-minute background/screen-off alarm; waiting for real scheduled trigger")
        awaitRing(alarm)
        Thread.sleep(1200)
        val automaticallyOpened=runCatching { activityView<View>(R.id.wakeSubmit)!=null }.getOrDefault(false)
        note("${if(automaticallyOpened)"PASS" else "LIMIT"} lock-screen full-screen challenge automatically opened: $automaticallyOpened")
        if(automaticallyOpened)capture("06_鎖屏數學響鈴")
        solve(alarm.id,"07_數學挑戰",requireUnlockAfter=false)
        if(!c.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
            Thread.sleep(600);capture("08_起床完成成果")
        } else note("PASS completed alarm returns to the secure system lock screen; no unlock bypass attempted")
    }
    @Test fun b_memoryColorAndMixedUseActualChallengeScreens() {
        listOf(WakeKind.MEMORY to "09_記憶翻牌",WakeKind.COLOR to "10_顏色辨識",WakeKind.MIXED to "11_混合挑戰").forEach { (kind,picture) ->
            launch();val a=scheduled(kind,"實機${kind.label}測試")
            awaitRing(a);solve(a.id,picture)
            if(kind==WakeKind.MEMORY) { Thread.sleep(600);capture("08_起床完成成果") }
        }
    }
    @Test fun c_emergencyCancelAndTwoSimultaneousAlarms() {
        launch();val cancelled=scheduled(WakeKind.MATH,"實機取消測試",4000)
        WakeStore(c).use { store -> store.change(cancelled.id) { it.copy(status=WakeStatus.CANCELLED,finishedAt=System.currentTimeMillis()) } }
        WakeScheduler.cancel(c,cancelled.id)
        val first=scheduled(WakeKind.MATH,"實機同時鬧鐘一",5000)
        val second=scheduled(WakeKind.COLOR,"實機同時鬧鐘二",5000)
        awaitRing(first)
        assertEquals(WakeStatus.CANCELLED,get(cancelled.id).status)
        assertEquals(WakeStatus.RINGING,get(second.id).status);assertEquals(0L,get(second.id).startedAt)
        note("PASS cancelled alarm did not ring; simultaneous second alarm durably queued")
        solveQueueFirst(first.id)
        until("second queued alarm starts") { get(second.id).startedAt>0 }
        launch(second.id)
        onView(withId(R.id.wakeEmergency)).perform(scrollTo(),click())
        confirmDialog()
        until("emergency result") { get(second.id).status==WakeStatus.EMERGENCY }
        until("emergency releases service") { !WakeService.running }
        until("emergency stops audio") { !playing() }
        Thread.sleep(600);capture("12_緊急停止成果")
        assertEquals(WakeStatus.COMPLETED,get(first.id).status)
        note("PASS queued alarm starts after first completes; emergency distinct from COMPLETED; actual audio/service stopped")
    }
    private fun solveQueueFirst(id: String) {
        launch(id)
        repeat(3) {
            val a=get(id);val answer=WakeRules.math(a.seed,a.round,a.difficulty).answer
            i.runOnMainSync { activityView<EditText>(R.id.wakeAnswer)?.setText(answer.toString()) }
            click(R.id.wakeSubmit);until("first queue answer") { get(id).round>a.round };Thread.sleep(400)
        }
        assertEquals(WakeStatus.COMPLETED,get(id).status)
    }
    @Test fun d_friendInvitationAcceptanceAndCancellationInDemoUi() {
        launch()
        i.runOnMainSync {
            activity().closeDetailFragment()
            activityView<BottomNavigationView>(R.id.bottomNavigation)?.selectedItemId=R.id.nav_wake
        }
        Thread.sleep(600)
        var demoVisible=false
        i.runOnMainSync { demoVisible=activityView<View>(R.id.wakeDemoArea)?.visibility==View.VISIBLE }
        if(!demoVisible)click(R.id.wakeDemo)
        i.runOnMainSync { activityView<Spinner>(R.id.wakeActor)?.setSelection(0) }
        Thread.sleep(500);click(R.id.wakeCreateFriend)
        onView(withId(R.id.wakeName)).perform(scrollTo(),replaceText("好友邀請實機測試"),closeSoftKeyboard())
        onView(withId(R.id.wakeSave)).perform(scrollTo(),click())
        confirmDialog()
        var a: WakeAlarm?=null
        until("friend invitation persists") { a=WakeStore(c).use { it.list().firstOrNull { row -> row.name=="好友邀請實機測試" && row.status==WakeStatus.INVITED } };a!=null }
        val alarm=requireNotNull(a);owned.add(alarm.id)
        assertEquals(WakeStore.DEMO_A,alarm.sender);assertEquals(WakeStore.DEMO_B,alarm.receiver)
        capture("13_好友邀請等待接受")
        i.runOnMainSync { activity().closeDetailFragment() }
        Thread.sleep(400)
        i.runOnMainSync { activityView<Spinner>(R.id.wakeActor)?.setSelection(1) }
        Thread.sleep(600)
        i.runOnMainSync {
            val list=activityView<LinearLayout>(R.id.wakeList) ?: error("Missing wake list")
            val button=(0 until list.childCount).map { list.getChildAt(it) }.filterIsInstance<Button>().first { it.text.contains(alarm.name) }
            button.performClick()
        }
        Thread.sleep(400)
        i.runOnMainSync {
            val actions=activityView<LinearLayout>(R.id.wakeDetailActions) ?: error("Missing actions")
            (0 until actions.childCount).map { actions.getChildAt(it) }.filterIsInstance<Button>().first { it.text.contains("接受並") }.performClick()
        }
        until("receiver accepts and schedules") { get(alarm.id).status==WakeStatus.SCHEDULED }
        capture("14_好友接受並排程")
        i.runOnMainSync {
            val actions=activityView<LinearLayout>(R.id.wakeDetailActions) ?: error("Missing actions")
            (0 until actions.childCount).map { actions.getChildAt(it) }.filterIsInstance<Button>().first { it.text.contains("取消這個") }.performClick()
        }
        confirmDialog("取消鬧鐘")
        try { until("receiver cancels") { get(alarm.id).status==WakeStatus.CANCELLED } }
        catch(error: AssertionError) {
            var detail=""
            i.runOnMainSync {
                val fragment=activity().supportFragmentManager.findFragmentById(R.id.detailContainer)
                detail="currentId=${fragment?.arguments?.getString("id")}; error=${activityView<TextView>(R.id.wakeDetailError)?.text}"
            }
            note("CANCEL_DIAGNOSTIC expectedId=${alarm.id}; status=${get(alarm.id).status}; $detail")
            capture("診斷_好友取消未通過")
            throw error
        }
        note("PASS demo UI: sender creates INVITED; receiver accepts to SCHEDULED and cancels; no cross-phone transport claimed")
    }
    @Test fun e_originalTripAndReminderStillWork() {
        launch()
        i.runOnMainSync { activity().closeDetailFragment();activityView<BottomNavigationView>(R.id.bottomNavigation)?.selectedItemId=R.id.nav_home }
        Thread.sleep(400)
        i.runOnMainSync {
            activityView<EditText>(R.id.etDestinationName)?.setText("實機集合・嘉義大學")
            activityView<EditText>(R.id.etTravelMins)?.setText("15")
            activityView<Button>(R.id.btnSaveTrip)?.performClick()
        }
        until("original trip saved") { com.example.myapplicationproject.db.DatabaseHelper(c).use { it.getTrips().firstOrNull()?.destinationName=="實機集合・嘉義大學" } }
        val trip=com.example.myapplicationproject.db.DatabaseHelper(c).use { it.getTrips().first() }
        val result=com.example.myapplicationproject.utils.TimeCalculator.calculateTripTimes(trip.arrivalDeadline,trip.prepMins,trip.travelMins,trip.lastMileMins,trip.bufferMins)
        assertTrue(result.latestDepartureTime<trip.arrivalDeadline)
        val notificationId="ontime-device-original-reminder".hashCode()
        com.example.myapplicationproject.utils.ReminderManager.scheduleReminder(c,"ontime-device-original-reminder","實機集合提醒測試","原有出門提醒接收器驗證",System.currentTimeMillis()+2000,29999)
        val manager=c.getSystemService(android.app.NotificationManager::class.java)
        until("original reminder posts actual notification") { manager.activeNotifications.any { it.id==notificationId } }
        manager.cancel(notificationId)
        com.example.myapplicationproject.utils.ReminderManager.cancelReminder(c,29999)
        com.example.myapplicationproject.utils.TripScheduler.cancelTripReminders(c)
        i.runOnMainSync {
            activityView<Button>(R.id.btnStep1Prep)?.performClick()
            activityView<Button>(R.id.btnStep2Leave)?.performClick()
            activityView<Button>(R.id.btnStep3Park)?.performClick()
            activityView<Button>(R.id.btnStep4Arrive)?.performClick()
        }
        until("original check-in persisted") { com.example.myapplicationproject.db.DatabaseHelper(c).use { it.getTripLogsByTripId(trip.id).any { row -> row.isComplete } } }
        confirmDialog()
        capture("15_原有行程與打卡")
        note("PASS original trip save, countdown calculation, AlarmManager reminder notification and four-stage check-in persistence; test reminders cancelled")
    }
    @Test fun f_recreationAndEveryRingtone() {
        launch()
        val systemNight=c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val audio=WakeAudio(c)
        try {
            WakeAudio.ids.forEach { tone ->
                var started=false
                i.runOnMainSync { started=audio.play(tone,false) }
                assertTrue("Unable to load ringtone $tone",started)
                until("ringtone $tone active") { playing() }
                i.runOnMainSync { audio.stop() }
                until("ringtone $tone stopped") { !playing() }
            }
        } finally { i.runOnMainSync { audio.stop() } }
        note("PASS all six ringtone IDs load/play and stop on this device")
        val a=scheduled(WakeKind.MEMORY,"實機重建記憶挑戰")
        awaitRing(a);launch(a.id)
        i.runOnMainSync {
            val row=activityView<LinearLayout>(R.id.wakeGame)?.getChildAt(0) as LinearLayout
            (row.getChildAt(0) as Button).performClick()
        }
        until("first card saved") { get(a.id).first==0 }
        capture("16_翻牌重建前")
        val previous=activity()
        i.runOnMainSync { previous.recreate() }
        until("new activity restores challenge") { runCatching { activity()!==previous && activityView<View>(R.id.wakeGame)!=null }.getOrDefault(false) }
        Thread.sleep(600)
        assertEquals(0,get(a.id).first)
        i.runOnMainSync {
            val row=activityView<LinearLayout>(R.id.wakeGame)?.getChildAt(0) as LinearLayout
            assertNotEquals("?",(row.getChildAt(0) as Button).text.toString())
        }
        capture("17_翻牌重建後保留進度")
        onView(withId(R.id.wakeEmergency)).perform(scrollTo(),click());confirmDialog()
        until("recreation test emergency stops") { get(a.id).status==WakeStatus.EMERGENCY && !WakeService.running }
        note("PASS activity recreation preserves flipped card in persisted data and actual UI; emergency remains usable")
        i.runOnMainSync { activity().closeDetailFragment();activityView<BottomNavigationView>(R.id.bottomNavigation)?.selectedItemId=R.id.nav_home }
        i.runOnMainSync { androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO) }
        Thread.sleep(1000)
        until("light activity resumed") { runCatching { activity() }.isSuccess }
        capture("18_新版首頁_淺色")
        val lightActivity=activity()
        i.runOnMainSync { androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM) }
        until("system theme recreation finished") {
            runCatching {
                val current=activity()
                (current.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)==systemNight &&
                    (systemNight==android.content.res.Configuration.UI_MODE_NIGHT_NO || current!==lightActivity)
            }.getOrDefault(false)
        }
        Thread.sleep(600)
        note("PASS light and system-dark app windows rendered; no global phone theme setting changed")
    }
}
