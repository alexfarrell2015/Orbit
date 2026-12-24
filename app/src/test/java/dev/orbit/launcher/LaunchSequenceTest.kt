package dev.orbit.launcher

import dev.orbit.launcher.ui.LaunchPhase
import dev.orbit.launcher.ui.launchPhaseFor
import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchSequenceTest {
    @Test
    fun ps5SequenceFadesBeforeArtworkAndLaunch() {
        assertEquals(
            listOf(
                LaunchPhase.InterfaceFade,
                LaunchPhase.FullscreenArtwork,
                LaunchPhase.ConsoleSound,
                LaunchPhase.Dispatch,
            ),
            launchPhaseFor("ps5"),
        )
    }

    @Test
    fun disabledAnimationStillDispatchesDirectly() {
        assertEquals(listOf(LaunchPhase.Dispatch), launchPhaseFor("none"))
    }
}
