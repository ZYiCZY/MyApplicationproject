package com.example.myapplicationproject

import com.example.myapplicationproject.models.Trip
import com.example.myapplicationproject.utils.TimeCalculator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** 驗證 getNextTripTimes：首頁顯示與提醒排程共用的「下一次行程」算法。 */
class NextTripTimesTest {
    private lateinit var originalZone: TimeZone

    @Before fun setZone() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Taipei"))
    }

    @After fun restoreZone() = TimeZone.setDefault(originalZone)

    /** 2026/12/14 的某個時刻（台北時間）。 */
    private fun at(day: Int, hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        clear(); set(2026, Calendar.DECEMBER, day, hour, minute, 0)
    }.timeInMillis

    // 08:30 抵達；路上 15 + 最後一哩 10 + 緩衝 5 = 出門 08:00；準備 20 = 起身 07:40
    private fun trip(savedDeadline: Long) = Trip(
        id = "t", arrivalDeadline = savedDeadline,
        prepMins = 20, travelMins = 15, lastMileMins = 10, bufferMins = 5
    )

    @Test fun beforeDeparture_usesToday() {
        val r = TimeCalculator.getNextTripTimes(trip(at(14, 8, 30)), emptyList(), at(14, 7, 0))
        assertEquals(at(14, 8, 30), r.targetArrivalMillis)
        assertEquals(at(14, 8, 0), r.calcResult.latestDepartureTime)
        assertEquals(at(14, 7, 40), r.calcResult.startPrepTime)
        assertFalse(r.isBetweenDepartureAndArrival)
    }

    @Test fun betweenDepartureAndArrival_flagsAndMovesToTomorrow() {
        val r = TimeCalculator.getNextTripTimes(trip(at(14, 8, 30)), emptyList(), at(14, 8, 10))
        assertTrue(r.isBetweenDepartureAndArrival)
        assertEquals(at(15, 8, 30), r.targetArrivalMillis)
        assertEquals(at(15, 8, 0), r.calcResult.latestDepartureTime)
    }

    @Test fun afterArrival_movesToTomorrowWithoutFlag() {
        val r = TimeCalculator.getNextTripTimes(trip(at(14, 8, 30)), emptyList(), at(14, 22, 0))
        assertFalse(r.isBetweenDepartureAndArrival)
        assertEquals(at(15, 8, 0), r.calcResult.latestDepartureTime)
    }

    @Test fun staleSavedDate_stillUsesTodaysTime() {
        // 行程是三天前存的；資料庫裡的日期已過期，仍要算出「今天」的 08:00 出門
        val r = TimeCalculator.getNextTripTimes(trip(at(11, 8, 30)), emptyList(), at(14, 6, 0))
        assertEquals(at(14, 8, 0), r.calcResult.latestDepartureTime)
    }
}
