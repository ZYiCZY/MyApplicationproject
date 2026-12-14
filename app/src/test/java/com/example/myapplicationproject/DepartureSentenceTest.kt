package com.example.myapplicationproject

import org.junit.Assert.assertEquals
import org.junit.Test

/** M4 動作句：只說要做的動作，不說時間。 */
class DepartureSentenceTest {
    @Test fun usesFirstItem() =
        assertEquals("現在起身，拿安全帽", DepartureActivity.actionSentence("安全帽,鑰匙,學生證"))

    @Test fun trimsAndAcceptsChineseComma() =
        assertEquals("現在起身，拿水壺", DepartureActivity.actionSentence(" ，水壺，聯絡簿"))

    @Test fun noItemsFallsBack() {
        assertEquals("現在起身，準備出門", DepartureActivity.actionSentence(""))
        assertEquals("現在起身，準備出門", DepartureActivity.actionSentence(" , ,"))
    }
}
