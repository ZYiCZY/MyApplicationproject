package com.example.myapplicationproject.wake

import kotlin.random.Random

enum class WakeStatus(val label: String) {
    INVITED("等待接受"), ACCEPTED("已接受・待排程"), SCHEDULED("等待響鈴"),
    RINGING("挑戰中"), COMPLETED("已完成"), DECLINED("已拒絕"), CANCELLED("已取消"),
    EMERGENCY("緊急停止"), TIMED_OUT("逾時停止"), MISSED("錯過響鈴"), INTERRUPTED("響鈴中斷")
}
enum class WakeKind(val label: String) { MATH("數學暖身"), MEMORY("記憶翻牌"), COLOR("顏色辨識"), MIXED("隨機挑戰") }
enum class WakeDifficulty(val label: String, val pairs: Int) { EASY("簡單",3), NORMAL("普通",4), HARD("困難",6) }

data class WakeAlarm(
    val id: String, val sender: String, val receiver: String, val triggerAt: Long,
    val zone: String, val name: String, val message: String, val tone: String,
    val vibrate: Boolean, val kind: WakeKind, val difficulty: WakeDifficulty,
    val count: Int, val share: Boolean, val seed: Int,
    val status: WakeStatus = WakeStatus.INVITED, val round: Int = 0, val wrong: Int = 0,
    val matched: Set<Int> = emptySet(), val first: Int = -1, val second: Int = -1,
    val flipUntil: Long = 0, val startedAt: Long = 0, val finishedAt: Long = 0,
    val correct: Int = 0, val allowColor: Boolean = true
) {
    val target: Int get() = if (kind == WakeKind.MEMORY) 1 else count
    val done: Boolean get() = round >= target
}
data class WakePermission(val owner: String, val peer: String, val allowed: Boolean = false,
    val share: Boolean = false, val color: Boolean = true)
data class MathQuestion(val text: String, val answer: Int)
data class ColorQuestion(val word: Int, val ink: Int, val askWord: Boolean) {
    val answer get() = if (askWord) word else ink
}

object WakeRules {
    const val MAX_RING_MS = 10 * 60 * 1000L
    val terminals = setOf(WakeStatus.COMPLETED, WakeStatus.DECLINED, WakeStatus.CANCELLED,
        WakeStatus.EMERGENCY, WakeStatus.TIMED_OUT, WakeStatus.MISSED, WakeStatus.INTERRUPTED)
    fun validate(a: WakeAlarm, now: Long): String? = when {
        a.triggerAt <= now -> "請選擇未來的日期與時間"
        a.name.isBlank() || a.name.length > 60 -> "鬧鐘名稱請填寫 1 至 60 字"
        a.message.length > 200 -> "起床留言最多 200 字"
        a.count !in listOf(3,5,10) -> "題數僅支援 3、5 或 10 題"
        a.tone !in listOf("energy","classic","gentle","funny","electronic","system") -> "請選擇內建鈴聲"
        else -> null
    }
    fun canStart(a: WakeAlarm, now: Long) = a.status == WakeStatus.SCHEDULED &&
        now >= a.triggerAt && now - a.triggerAt < MAX_RING_MS
    fun canFinish(a: WakeAlarm) = a.status == WakeStatus.RINGING && a.done
    fun kind(a: WakeAlarm): WakeKind {
        if (a.kind == WakeKind.COLOR && !a.allowColor) return WakeKind.MATH
        if (a.kind != WakeKind.MIXED) return a.kind
        val kinds = if (a.allowColor) listOf(WakeKind.MATH,WakeKind.MEMORY,WakeKind.COLOR)
            else listOf(WakeKind.MATH,WakeKind.MEMORY)
        // Cycle a seeded shuffled set so short mixed sessions include every enabled game.
        return kinds.shuffled(Random(a.seed))[a.round % kinds.size]
    }
    fun math(seed: Int, round: Int, difficulty: WakeDifficulty): MathQuestion {
        val r = Random(seed + round * 7919)
        val x = r.nextInt(2, if (difficulty == WakeDifficulty.HARD) 100 else 20)
        val y = r.nextInt(2, 13)
        return when(difficulty) {
            WakeDifficulty.EASY -> if(r.nextBoolean()) MathQuestion("$x + $y = ?",x+y)
                else MathQuestion("${x+y} − $y = ?",x)
            WakeDifficulty.NORMAL -> when(r.nextInt(3)) {
                0 -> MathQuestion("$x × $y = ?",x*y)
                1 -> MathQuestion("${x*y} ÷ $y = ?",x)
                else -> MathQuestion("$x + $y × 2 = ?",x+y*2)
            }
            WakeDifficulty.HARD -> MathQuestion("($x + $y) × 3 − $y = ?",(x+y)*3-y)
        }
    }
    fun color(seed: Int, round: Int, difficulty: WakeDifficulty): ColorQuestion {
        val r = Random(seed + round * 3571)
        val ink = r.nextInt(4)
        val word = (ink + r.nextInt(1,4)) % 4
        return ColorQuestion(word,ink,difficulty == WakeDifficulty.HARD && r.nextBoolean())
    }
    fun board(a: WakeAlarm) = (0 until a.difficulty.pairs).flatMap { listOf(it,it) }
        .shuffled(Random(a.seed + a.round * 101))
    fun advance(a: WakeAlarm) = a.copy(round=a.round+1,correct=a.correct+1,
        matched=emptySet(),first=-1,second=-1,flipUntil=0)
    fun answer(a: WakeAlarm, answer: Int): WakeAlarm {
        if (a.status != WakeStatus.RINGING || a.done) return a
        val expected = when(kind(a)) {
            WakeKind.MATH -> math(a.seed,a.round,a.difficulty).answer
            WakeKind.COLOR -> color(a.seed,a.round,a.difficulty).answer
            else -> return a
        }
        return if(answer == expected) advance(a) else a.copy(wrong=a.wrong+1)
    }
    fun flip(a: WakeAlarm, index: Int, now: Long): WakeAlarm {
        if(a.status != WakeStatus.RINGING || a.done || kind(a) != WakeKind.MEMORY) return a
        val cards = board(a)
        var s = a
        if(s.second >= 0) {
            if(now < s.flipUntil) return s
            s = s.copy(first=-1,second=-1,flipUntil=0)
        }
        if(index !in cards.indices || index in s.matched || index == s.first) return s
        if(s.first < 0) return s.copy(first=index)
        if(cards[s.first] != cards[index]) return s.copy(second=index,flipUntil=now+900,wrong=s.wrong+1)
        val matched = s.matched + s.first + index
        return if(matched.size == cards.size) advance(s).copy(correct=s.correct+1)
            else s.copy(matched=matched,first=-1,correct=s.correct+1)
    }
}
