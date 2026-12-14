package com.example.myapplicationproject

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.wake.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WakeStorageTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun concurrentDuplicateDeliveryOnlyClaimsOneAlarm() {
        val filename="wake_claim_test.db"
        context.deleteDatabase(filename)
        try {
            val a=WakeAlarm("claim","a","b",2000,"UTC","測試","","classic",false,WakeKind.MATH,
                WakeDifficulty.EASY,3,false,1,status=WakeStatus.SCHEDULED)
            WakeStore(context,filename).use { it.insert(a) }
            val claims=java.util.concurrent.atomic.AtomicInteger(0)
            val pool=java.util.concurrent.Executors.newFixedThreadPool(2)
            try {
                val jobs=(1..2).map { pool.submit {
                    WakeStore(context,filename).use { store -> store.change(a.id) {
                        if(WakeRules.canStart(it,2000)) { claims.incrementAndGet();it.copy(status=WakeStatus.RINGING) } else it
                    } }
                } }
                jobs.forEach { it.get(10,java.util.concurrent.TimeUnit.SECONDS) }
                assertEquals(1,claims.get())
                WakeStore(context,filename).use { store ->
                    store.change(a.id) { it.copy(status=WakeStatus.CANCELLED) }
                    assertFalse(WakeRules.canStart(requireNotNull(store.get(a.id)),2000))
                }
            } finally { pool.shutdownNow() }
        } finally { context.deleteDatabase(filename) }
    }
    @Test fun permissionsDefaultToNoRemoteControlAndRoundTrip() {
        val filename="wake_permission_test.db"
        context.deleteDatabase(filename)
        try { WakeStore(context,filename).use { store ->
            assertFalse(store.permission("receiver","sender").allowed)
            val p=WakePermission("receiver","sender",true,true,false)
            store.permission(p);assertEquals(p,store.permission("receiver","sender"))
            assertFalse(store.permission("sender","receiver").allowed)
        } } finally { context.deleteDatabase(filename) }
    }
    @Test fun allNewXmlScreensInflateWithTheAppTheme() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val themed=android.view.ContextThemeWrapper(context,R.style.Theme_MyApplicationproject)
            listOf(R.layout.fragment_wake_hub,R.layout.fragment_wake_editor,R.layout.fragment_wake_detail,R.layout.fragment_wake_ring).forEach {
                val view=android.view.LayoutInflater.from(themed).inflate(it,null,false)
                assertNotNull(view)
            }
        }
    }
    @Test fun migrationFromVersionFourPreservesEveryExistingTable() {
        val filename="wake_migration_test.db"
        context.deleteDatabase(filename)
        val path=context.getDatabasePath(filename)
        path.parentFile?.mkdirs()
        try {
            SQLiteDatabase.openOrCreateDatabase(path,null).use { db ->
                listOf("User","Event","Trip","TripLog").forEach { table ->
                    db.execSQL("CREATE TABLE $table (id TEXT PRIMARY KEY, sentinel TEXT)")
                    db.execSQL("INSERT INTO $table VALUES ('keep','資料保留')")
                }
                db.version=4
            }
            DatabaseHelper(context,filename).use { helper ->
                val db=helper.writableDatabase
                assertEquals(6,db.version)
                listOf("User","Event","Trip","TripLog").forEach { table ->
                    db.rawQuery("SELECT sentinel FROM $table WHERE id='keep'",null).use { c ->
                        assertTrue(c.moveToFirst());assertEquals("資料保留",c.getString(0))
                    }
                }
                // v6 新增的自動記錄欄位：舊紀錄預設為手動（0）
                db.rawQuery("SELECT leftHomeAuto, parkedAuto FROM TripLog WHERE id='keep'",null).use { c ->
                    assertTrue(c.moveToFirst());assertEquals(0,c.getInt(0));assertEquals(0,c.getInt(1))
                }
                db.rawQuery("SELECT count(*) FROM WakeAlarm",null).use { c -> assertTrue(c.moveToFirst());assertEquals(0,c.getInt(0)) }
                WakeStore.schema(db) // Idempotent schema creation.
            }
        } finally { context.deleteDatabase(filename) }
    }
    @Test fun persistedPayloadRestoresRingtoneAndPartialMemoryProgressExactly() {
        val a=WakeAlarm("storage","demo:a","demo:b",3000,"Asia/Taipei","早餐","加油","gentle",true,
            WakeKind.MEMORY,WakeDifficulty.HARD,10,true,152,status=WakeStatus.RINGING,round=0,wrong=2,
            matched=setOf(1,4),first=3,second=5,flipUntil=7000,startedAt=5000,correct=1,allowColor=false)
        assertEquals(a,WakeStore.decode(WakeStore.encode(a)))
    }
    @Test fun payloadRoundTripsAllKindsDifficultiesTonesAndOutcomes() {
        WakeKind.entries.forEach { kind -> WakeDifficulty.entries.forEach { difficulty ->
            WakeAudio.ids.forEach { tone -> WakeStatus.entries.forEach { status ->
                val a=WakeAlarm("storage","a","b",3000,"UTC","測試","留言",tone,false,kind,difficulty,5,false,1,status=status)
                assertEquals(a,WakeStore.decode(WakeStore.encode(a)))
            } }
        } }
    }
}
