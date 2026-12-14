package com.example.myapplicationproject.wake

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.example.myapplicationproject.db.DatabaseHelper
import org.json.JSONArray
import org.json.JSONObject

/** All callers use IO. JSON payload is versioned; indexed lifecycle columns support atomic claims. */
class WakeStore(context: Context, databaseName: String = "ontime.db") : AutoCloseable {
    private val helper = DatabaseHelper(context.applicationContext,databaseName)
    companion object {
        const val SELF = "local:self"
        const val DEMO_A = "demo:橙橙"
        const val DEMO_B = "demo:小葵"
        fun name(id: String) = id.substringAfter(':') .let { if(id==SELF) "我自己" else it }
        fun schema(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS WakeAlarm (id TEXT PRIMARY KEY, status TEXT NOT NULL, triggerAt INTEGER NOT NULL, payload TEXT NOT NULL)")
            db.execSQL("CREATE INDEX IF NOT EXISTS WakeAlarm_due ON WakeAlarm(status,triggerAt)")
            db.execSQL("CREATE TABLE IF NOT EXISTS WakePermission (owner TEXT NOT NULL, peer TEXT NOT NULL, allowed INTEGER NOT NULL, share INTEGER NOT NULL, color INTEGER NOT NULL, PRIMARY KEY(owner,peer))")
        }
        fun encode(a: WakeAlarm): String = JSONObject().apply {
            put("schemaVersion",1)
            put("id",a.id);put("sender",a.sender);put("receiver",a.receiver);put("triggerAt",a.triggerAt)
            put("zone",a.zone);put("name",a.name);put("message",a.message);put("tone",a.tone)
            put("vibrate",a.vibrate);put("kind",a.kind.name);put("difficulty",a.difficulty.name)
            put("count",a.count);put("share",a.share);put("seed",a.seed);put("status",a.status.name)
            put("round",a.round);put("wrong",a.wrong);put("matched",JSONArray(a.matched.toList()))
            put("first",a.first);put("second",a.second);put("flipUntil",a.flipUntil)
            put("startedAt",a.startedAt);put("finishedAt",a.finishedAt);put("correct",a.correct)
            put("allowColor",a.allowColor)
        }.toString()
        fun decode(raw: String): WakeAlarm = JSONObject(raw).let { j ->
            val m = j.getJSONArray("matched")
            WakeAlarm(j.getString("id"),j.getString("sender"),j.getString("receiver"),j.getLong("triggerAt"),
                j.getString("zone"),j.getString("name"),j.getString("message"),j.getString("tone"),
                j.getBoolean("vibrate"),WakeKind.valueOf(j.getString("kind")),WakeDifficulty.valueOf(j.getString("difficulty")),
                j.getInt("count"),j.getBoolean("share"),j.getInt("seed"),WakeStatus.valueOf(j.getString("status")),
                j.getInt("round"),j.getInt("wrong"),(0 until m.length()).map { m.getInt(it) }.toSet(),
                j.getInt("first"),j.getInt("second"),j.getLong("flipUntil"),j.getLong("startedAt"),
                j.getLong("finishedAt"),j.getInt("correct"),j.optBoolean("allowColor",true))
        }
    }
    fun list(): List<WakeAlarm> = helper.readableDatabase.rawQuery("SELECT payload FROM WakeAlarm ORDER BY triggerAt DESC",null).use { c ->
        buildList { while(c.moveToNext()) add(decode(c.getString(0))) }
    }
    fun get(id: String): WakeAlarm? = helper.readableDatabase.rawQuery("SELECT payload FROM WakeAlarm WHERE id=?",arrayOf(id)).use { c ->
        if(c.moveToFirst()) decode(c.getString(0)) else null
    }
    fun insert(a: WakeAlarm) {
        check(helper.writableDatabase.insertWithOnConflict("WakeAlarm",null,values(a),SQLiteDatabase.CONFLICT_IGNORE) != -1L) { "鬧鐘已存在，請勿重複送出" }
    }
    /** Serialize read-modify-write across activity, service and receivers. */
    fun change(id: String, action: (WakeAlarm) -> WakeAlarm): WakeAlarm? {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val old = get(id) ?: return null
            val next = action(old)
            db.update("WakeAlarm",values(next),"id=?",arrayOf(id))
            db.setTransactionSuccessful()
            return next
        } finally { db.endTransaction() }
    }
    private fun values(a: WakeAlarm) = ContentValues().apply {
        put("id",a.id);put("status",a.status.name);put("triggerAt",a.triggerAt);put("payload",encode(a))
    }
    fun permission(owner: String, peer: String): WakePermission = helper.readableDatabase.rawQuery(
        "SELECT allowed,share,color FROM WakePermission WHERE owner=? AND peer=?",arrayOf(owner,peer)).use { c ->
        if(c.moveToFirst()) WakePermission(owner,peer,c.getInt(0)==1,c.getInt(1)==1,c.getInt(2)==1) else WakePermission(owner,peer)
    }
    fun permission(p: WakePermission) {
        helper.writableDatabase.insertWithOnConflict("WakePermission",null,ContentValues().apply {
            put("owner",p.owner);put("peer",p.peer);put("allowed",if(p.allowed)1 else 0)
            put("share",if(p.share)1 else 0);put("color",if(p.color)1 else 0)
        },SQLiteDatabase.CONFLICT_REPLACE)
    }
    override fun close() = helper.close()
}

/** Transport boundary. A production implementation must authenticate identities on a server,
 * enforce recipient consent, and deliver idempotent versioned events; never trust client IDs. */
interface WakeSyncGateway { fun invite(alarm: WakeAlarm) }
class LocalDemoGateway(private val store: WakeStore) : WakeSyncGateway {
    override fun invite(alarm: WakeAlarm) {
        require(alarm.sender in setOf(WakeStore.SELF,WakeStore.DEMO_A,WakeStore.DEMO_B))
        require(alarm.receiver in setOf(WakeStore.SELF,WakeStore.DEMO_A,WakeStore.DEMO_B))
        store.insert(alarm)
    }
}
