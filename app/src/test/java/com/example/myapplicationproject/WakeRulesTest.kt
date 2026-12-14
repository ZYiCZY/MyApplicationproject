package com.example.myapplicationproject

import com.example.myapplicationproject.wake.*
import com.example.myapplicationproject.models.*
import com.example.myapplicationproject.utils.TimeCalculator
import org.junit.Assert.*
import org.junit.Test

class WakeRulesTest {
    private fun alarm(kind: WakeKind=WakeKind.MATH,difficulty: WakeDifficulty=WakeDifficulty.EASY,count: Int=3)=
        WakeAlarm("test","a","b",2000,"Asia/Taipei","早餐","早安","energy",true,kind,difficulty,count,false,42,status=WakeStatus.RINGING,startedAt=2000)
    @Test fun easyArithmeticMatchesIndependentParsing() {
        repeat(1000) { seed ->
            val q=WakeRules.math(seed,0,WakeDifficulty.EASY)
            val values=Regex("\\d+").findAll(q.text).map { it.value.toInt() }.toList()
            assertEquals(if(q.text.contains('+'))values[0]+values[1] else values[0]-values[1],q.answer)
        }
    }
    @Test fun normalArithmeticHasExactDivisionAndCorrectPrecedence() {
        repeat(1500) { seed ->
            val q=WakeRules.math(seed,1,WakeDifficulty.NORMAL)
            val n=Regex("\\d+").findAll(q.text).map { it.value.toInt() }.toList()
            val expected=when {
                q.text.contains('÷') -> { assertTrue(n[1]>0);assertEquals(0,n[0]%n[1]);n[0]/n[1] }
                q.text.contains('+') -> n[0]+n[1]*n[2]
                else -> n[0]*n[1]
            }
            assertEquals(expected,q.answer)
        }
    }
    @Test fun hardArithmeticIsCorrect() {
        repeat(1000) { seed ->
            val q=WakeRules.math(seed,2,WakeDifficulty.HARD)
            val n=Regex("\\d+").findAll(q.text).map { it.value.toInt() }.toList()
            assertEquals((n[0]+n[1])*n[2]-n[3],q.answer)
        }
    }
    @Test fun colorQuestionsKeepWordAndInkDifferentAndValidateRightTarget() {
        WakeDifficulty.entries.forEach { d -> repeat(500) { seed ->
            val q=WakeRules.color(seed,1,d)
            assertNotEquals(q.word,q.ink);assertTrue(q.ink in 0..3);assertTrue(q.word in 0..3)
            assertEquals(if(q.askWord)q.word else q.ink,q.answer)
        } }
    }
    @Test fun wrongAnswersNeverAdvance() {
        val a=alarm();val next=WakeRules.answer(a,Int.MIN_VALUE)
        assertEquals(0,next.round);assertEquals(1,next.wrong);assertFalse(WakeRules.canFinish(next))
    }
    @Test fun configuredQuestionCountsAreEnforced() {
        listOf(3,5,10).forEach { count ->
            var a=alarm(count=count)
            repeat(count) { a=WakeRules.answer(a,WakeRules.math(a.seed,a.round,a.difficulty).answer) }
            assertEquals(count,a.round);assertEquals(count,a.correct);assertTrue(WakeRules.canFinish(a))
            assertEquals(a,WakeRules.answer(a,0))
        }
    }
    @Test fun boardContainsExactlyTwoOfEveryFruitAtEveryDifficulty() {
        WakeDifficulty.entries.forEach { d ->
            val b=WakeRules.board(alarm(WakeKind.MEMORY,d))
            assertEquals(d.pairs*2,b.size);assertEquals(d.pairs,b.toSet().size)
            assertTrue(b.groupingBy { it }.eachCount().values.all { it==2 })
        }
    }
    @Test fun sameCardCannotMatchItself() {
        val a=WakeRules.flip(alarm(WakeKind.MEMORY),0,0)
        assertEquals(a,WakeRules.flip(a,0,10));assertTrue(a.matched.isEmpty())
    }
    @Test fun mismatchedCardsStayVisibleThenFlipBack() {
        var a=alarm(WakeKind.MEMORY);val board=WakeRules.board(a)
        val other=board.indices.first { board[it]!=board[0] }
        a=WakeRules.flip(a,0,0);a=WakeRules.flip(a,other,10)
        assertEquals(1,a.wrong);assertEquals(other,a.second)
        assertEquals(a,WakeRules.flip(a,2,20))
        val next=WakeRules.flip(a,0,1000)
        assertEquals(0,next.first);assertEquals(-1,next.second)
    }
    @Test fun matchingAllPairsCompletesOneBoardAndCountsEachPairOnce() {
        WakeDifficulty.entries.forEach { d ->
            var a=alarm(WakeKind.MEMORY,d)
            val board=WakeRules.board(a)
            board.indices.groupBy { board[it] }.values.forEach { pair ->
                a=WakeRules.flip(a,pair[0],1000);a=WakeRules.flip(a,pair[1],1001)
            }
            assertTrue(a.done);assertEquals(d.pairs,a.correct);assertEquals(0,a.wrong)
        }
    }
    @Test fun outOfRangeCardInputIsIgnored() {
        val a=alarm(WakeKind.MEMORY)
        assertEquals(a,WakeRules.flip(a,-1,0));assertEquals(a,WakeRules.flip(a,999,0))
    }
    @Test fun mixedModeCoversEveryEnabledKind() {
        val a=alarm(WakeKind.MIXED)
        assertEquals(setOf(WakeKind.MATH,WakeKind.MEMORY,WakeKind.COLOR),(0..2).map { WakeRules.kind(a.copy(round=it)) }.toSet())
        repeat(100) { assertNotEquals(WakeKind.COLOR,WakeRules.kind(a.copy(round=it,allowColor=false))) }
    }
    @Test fun disablingColorFallsBackToMath() { assertEquals(WakeKind.MATH,WakeRules.kind(alarm(WakeKind.COLOR).copy(allowColor=false))) }
    @Test fun cancelledAndCompletedAlarmsNeverTrigger() {
        WakeRules.terminals.forEach { assertFalse(WakeRules.canStart(alarm().copy(status=it),2000)) }
    }
    @Test fun onlyDueScheduledAlarmsCanBeClaimed() {
        val a=alarm().copy(status=WakeStatus.SCHEDULED)
        assertFalse(WakeRules.canStart(a,1999));assertTrue(WakeRules.canStart(a,2000))
        assertFalse(WakeRules.canStart(a,2000+WakeRules.MAX_RING_MS))
        assertFalse(WakeRules.canStart(a.copy(status=WakeStatus.RINGING),2000))
    }
    @Test fun validationRejectsPastDatesUnknownTonesAndInvalidCounts() {
        assertNull(WakeRules.validate(alarm(),1000))
        assertNotNull(WakeRules.validate(alarm(),2000))
        assertNotNull(WakeRules.validate(alarm().copy(tone="content://private"),1000))
        assertNotNull(WakeRules.validate(alarm().copy(count=4),1000))
        assertNotNull(WakeRules.validate(alarm().copy(name=""),1000))
    }
    @Test fun terminalStatesIgnoreAnswersAndFlips() {
        val a=alarm().copy(status=WakeStatus.EMERGENCY)
        assertEquals(a,WakeRules.answer(a,1));assertFalse(WakeRules.canFinish(a))
    }
    @Test fun deterministicSeedPreservesQuestionsAndBoardsOnRecreation() {
        val a=alarm(WakeKind.MEMORY)
        assertEquals(WakeRules.board(a),WakeRules.board(a.copy()))
        assertEquals(WakeRules.math(42,3,WakeDifficulty.HARD),WakeRules.math(42,3,WakeDifficulty.HARD))
    }
    @Test fun originalTimeCalculationHandlesCrossMidnight() {
        val deadline=1_800_000L
        val result=TimeCalculator.calculateTripTimes(deadline,20,15,10,5)
        assertEquals(deadline-30*60_000,result.latestDepartureTime)
        assertEquals(deadline-50*60_000,result.startPrepTime)
    }
    @Test fun originalMedianIgnoresIncompleteLogs() {
        val logs=(1..5).map { TripLog(tripId="a",isComplete=true,actualPrepMins=it*10,actualTravelMins=it,actualLastMileMins=it) }
        val suggestion=TimeCalculator.calculatePersonalizedSuggestion(logs+TripLog(isComplete=false,actualPrepMins=999))
        assertEquals(30,suggestion?.suggestedPrepMins);assertEquals(5,suggestion?.sampleCount)
    }
}
