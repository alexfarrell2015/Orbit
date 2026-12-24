package dev.orbit.launcher

import dev.orbit.launcher.art.manualSteamAppId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MetadataMatchingTest {
    @Test
    fun hotPursuitRemasteredMatchesItsSteamAppId() {
        assertEquals(1262580, manualSteamAppId("Need for Speed: Hot Pursuit Remastered"))
        assertEquals(1262580, manualSteamAppId("Need for Speed Hot Pursuit - Remastered"))
    }

    @Test
    fun unrelatedTitleDoesNotUseAManualId() {
        assertNull(manualSteamAppId("Unrelated Racing Game"))
    }
}
