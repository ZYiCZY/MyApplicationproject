package com.example.myapplicationproject

import com.example.myapplicationproject.models.Trip
import com.example.myapplicationproject.models.TripLog
import com.example.myapplicationproject.utils.CheckInProgress
import com.example.myapplicationproject.utils.EtaAudience
import com.example.myapplicationproject.utils.EtaRules
import com.example.myapplicationproject.utils.TripWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** S1 預計抵達通知：預計抵達時間、是否提醒告知、訊息範本。 */
class EtaRulesTest {
    private val m = 60 * 1000L

    // 出門 08:00（第 480 分鐘）、抵達期限 08:30；路上 15、最後一哩 10、緩衝 5
    private val window = TripWindow(departure = 480 * m, arrival = 510 * m)

    private fun est(progress: CheckInProgress, nowMin: Long) =
        EtaRules.estimate(window, travelMins = 15, lastMileMins = 10, progress = progress, now = nowMin * m)

    @Test fun notLeftYet_beforeDeparture_isOnTime() {
        val e = est(CheckInProgress(), 470)
        assertEquals(505 * m, e.etaMillis) // 08:00 + 25 = 08:25，緩衝 5 分鐘還在
        assertEquals(0, e.lateMinutes)
    }

    @Test fun notLeftYet_afterDeparture_becomesLate() {
        val e = est(CheckInProgress(), 492) // 08:12 還沒出門
        assertEquals(517 * m, e.etaMillis) // 08:37
        assertEquals(7, e.lateMinutes)
    }

    @Test fun leftHome_usesDepartureTimePlusRemainingSegments() {
        val e = est(CheckInProgress(leftHome = 490 * m), 495)
        assertEquals(515 * m, e.etaMillis) // 08:10 出門 + 25 = 08:35
        assertEquals(5, e.lateMinutes)
        // 路上比預期久：現在 08:40 還沒到，至少還要最後一哩
        assertEquals(530 * m, est(CheckInProgress(leftHome = 490 * m), 520).etaMillis)
    }

    @Test fun parked_onlyLastMileRemains() {
        val e = est(CheckInProgress(leftHome = 480 * m, parked = 494 * m), 495)
        assertEquals(504 * m, e.etaMillis)
        assertEquals(0, e.lateMinutes)
    }

    @Test fun lateMinutesRoundUp() {
        val e = EtaRules.estimate(window, 15, 10, CheckInProgress(leftHome = 485 * m + 1), 486 * m)
        assertEquals(1, e.lateMinutes) // 晚 1 毫秒也算晚 1 分鐘
        assertEquals(511 * m, e.etaMillis) // 預計抵達也進位到整分鐘，與「晚 1 分鐘」一致
    }

    @Test fun offerShare_onlyWhenLateAndNotYetSharedOrFiveMinutesWorse() {
        val late = est(CheckInProgress(), 492) // 08:37，晚 7 分鐘
        assertTrue(EtaRules.shouldOfferShare(late, null))
        assertFalse(EtaRules.shouldOfferShare(late, 517 * m)) // 已告知 08:37
        assertFalse(EtaRules.shouldOfferShare(late, 513 * m)) // 只多晚 4 分鐘
        assertTrue(EtaRules.shouldOfferShare(late, 512 * m)) // 多晚 5 分鐘 → 再提醒
        assertFalse(EtaRules.shouldOfferShare(est(CheckInProgress(), 470), null)) // 來得及不提醒
    }

    @Test fun currentWindow_picksTheWindowContainingNow() {
        val tomorrow = TripWindow(window.departure + 1440 * m, window.arrival + 1440 * m)
        assertEquals(window, EtaRules.currentWindow(listOf(window, tomorrow), 495 * m))
        assertNull(EtaRules.currentWindow(listOf(window, tomorrow), 1000 * m))
    }

    @Test fun messages_haveEtaAndNoSelfBlameWords() {
        for (audience in EtaAudience.values()) {
            for (late in listOf(0, 12)) {
                val msg = EtaRules.message(audience, "08:42", late, "嘉義大學蘭潭校區")
                assertTrue(msg, msg.contains("08:42"))
                if (late > 0) assertTrue(msg, msg.contains("12 分鐘"))
                EtaRules.FORBIDDEN_WORDS.forEach { assertFalse("$audience 含有「$it」", msg.contains(it)) }
            }
        }
    }

    @Test fun currentEstimate_skipsAfterArrivalAndOutsideWindow() {
        val zone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Taipei"))
        try {
            fun at(h: Int, min: Int) = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 17, h, min, 0) }.timeInMillis
            val trip = Trip(id = "t", arrivalDeadline = at(8, 30), prepMins = 20, travelMins = 15, lastMileMins = 10, bufferMins = 5)
            // 08:12 還沒出門 → 08:37 到，晚 7 分鐘
            assertEquals(7, EtaRules.currentEstimate(trip, emptyList(), CheckInProgress(), at(8, 12))!!.lateMinutes)
            // 雨天：路上多 10 分鐘 → 晚 17 分鐘
            assertEquals(17, EtaRules.currentEstimate(trip.copy(isRainyDay = true), emptyList(), CheckInProgress(), at(8, 12))!!.lateMinutes)
            // 已按過到達 → 不再顯示
            val arrived = TripLog(id = "l", tripId = "t", arrivedTime = at(8, 20))
            assertNull(EtaRules.currentEstimate(trip, listOf(arrived), CheckInProgress(), at(8, 25)))
            // 不在行程時段
            assertNull(EtaRules.currentEstimate(trip, emptyList(), CheckInProgress(), at(14, 0)))
        } finally {
            TimeZone.setDefault(zone)
        }
    }
}
