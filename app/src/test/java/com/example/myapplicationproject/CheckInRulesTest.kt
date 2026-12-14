package com.example.myapplicationproject

import com.example.myapplicationproject.models.Trip
import com.example.myapplicationproject.utils.CheckInProgress
import com.example.myapplicationproject.utils.CheckInRules
import com.example.myapplicationproject.utils.TimeCalculator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** M3 定位圍欄自動記錄：時段判斷與各階段寫入規則。 */
class CheckInRulesTest {
    private lateinit var originalZone: TimeZone

    @Before fun setZone() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Taipei"))
    }

    @After fun restoreZone() = TimeZone.setDefault(originalZone)

    private fun at(day: Int, hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        clear(); set(2026, Calendar.DECEMBER, day, hour, minute, 0)
    }.timeInMillis

    // 08:30 抵達、08:00 出門（同 NextTripTimesTest）
    private fun trip(hour: Int = 8, minute: Int = 30) = Trip(
        id = "t", arrivalDeadline = at(1, hour, minute),
        prepMins = 20, travelMins = 15, lastMileMins = 10, bufferMins = 5
    )

    private fun inWindow(trip: Trip, now: Long) =
        CheckInRules.isWithinTripWindow(now, TimeCalculator.getTripWindows(trip, emptyList(), now))

    @Test fun window_coversNinetyMinutesBeforeDepartureToHourAfterArrival() {
        val t = trip()
        assertFalse(inWindow(t, at(14, 6, 29))) // 出門前 91 分鐘
        assertTrue(inWindow(t, at(14, 6, 30)))
        assertTrue(inWindow(t, at(14, 9, 30)))
        assertFalse(inWindow(t, at(14, 9, 31)))
        assertFalse(inWindow(t, at(14, 21, 0))) // 晚上出門買宵夜不算
    }

    @Test fun window_handlesTripAcrossMidnight() {
        // 00:30 抵達 → 00:00 出門：前一天 23:00 離家也要算
        val t = trip(0, 30)
        assertTrue(inWindow(t, at(14, 23, 0)))
        assertTrue(inWindow(t, at(15, 0, 10)))
        assertFalse(inWindow(t, at(14, 12, 0)))
    }

    @Test fun leaveHome_recordsAutoOnce() {
        val first = CheckInRules.onLeaveHome(CheckInProgress(), "t", 100L, inWindow = true)!!
        assertEquals(100L, first.leftHome)
        assertTrue(first.leftHomeAuto)
        assertNull(CheckInRules.onLeaveHome(first, "t", 200L, inWindow = true))
        assertNull(CheckInRules.onLeaveHome(CheckInProgress(), "t", 100L, inWindow = false))
    }

    @Test fun leaveHome_doesNotOverwriteManualOrAfterArrival() {
        val manual = CheckInProgress(tripId = "t", leftHome = 50L, leftHomeAuto = false)
        assertNull(CheckInRules.onLeaveHome(manual, "t", 100L, inWindow = true))
        val parked = CheckInProgress(tripId = "t", parked = 80L)
        assertNull(CheckInRules.onLeaveHome(parked, "t", 100L, inWindow = true))
    }

    @Test fun returnHome_clearsOnlyAutoDeparture() {
        val auto = CheckInProgress(tripId = "t", startPrep = 10L, leftHome = 100L, leftHomeAuto = true)
        val cleared = CheckInRules.onReturnHome(auto)!!
        assertNull(cleared.leftHome)
        assertEquals(10L, cleared.startPrep)
        // 再次離開會重新記錄
        assertEquals(300L, CheckInRules.onLeaveHome(cleared, "t", 300L, inWindow = true)!!.leftHome)
        // 手動按的出門時間不清除
        assertNull(CheckInRules.onReturnHome(auto.copy(leftHomeAuto = false)))
    }

    @Test fun enterDestination_recordsParkedAfterDeparture() {
        val left = CheckInProgress(tripId = "t", leftHome = 100L, leftHomeAuto = true)
        val arrived = CheckInRules.onEnterDestination(left, "t", 500L, inWindow = true)!!
        assertEquals(500L, arrived.parked)
        assertTrue(arrived.parkedAuto)
        assertNull(CheckInRules.onEnterDestination(arrived, "t", 600L, inWindow = true))
        assertNull(CheckInRules.onEnterDestination(left, "t", 90L, inWindow = true))
        assertNull(CheckInRules.onEnterDestination(left, "t", 500L, inWindow = false))
    }

    @Test fun progress_becomesStaleAfterSixteenHours() {
        val p = CheckInProgress(tripId = "t", startPrep = 0L)
        assertFalse(CheckInRules.isStale(p, CheckInRules.STALE_AFTER_MS))
        assertTrue(CheckInRules.isStale(p, CheckInRules.STALE_AFTER_MS + 1))
        assertFalse(CheckInRules.isStale(CheckInProgress(), Long.MAX_VALUE))
    }
}
