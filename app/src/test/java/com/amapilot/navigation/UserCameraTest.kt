package com.amapilot.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class UserCameraTest {
    @Test
    fun anchorsWithinTheMapAreaBetweenCards() {
        assertEquals(690, phoneFollowAnchorY(1000, cardBottom = 200, barTop = 900))
        assertEquals(550, phoneFollowAnchorY(1000, cardBottom = 200, barTop = 700))
    }

    @Test
    fun fallsBackWhileLayoutIsUnmeasuredOrTooSmall() {
        assertEquals(700, phoneFollowAnchorY(1000, cardBottom = 0, barTop = 0))
        assertEquals(700, phoneFollowAnchorY(1000, cardBottom = 400, barTop = 500))
        assertEquals(0, phoneFollowAnchorY(0, cardBottom = 0, barTop = 0))
    }
}
