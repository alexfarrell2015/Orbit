package dev.orbit.launcher

import dev.orbit.launcher.ui.Key
import dev.orbit.launcher.ui.SearchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchNavigationTest {
    @Test
    fun russianKeyboardLayoutIsAvailableAndControllerNavigationIsUsable() {
        val state = SearchState(initialLang = 2) { emptyList() }
        assertTrue(state.rows.flatten().isNotEmpty())
        state.moveCol(1)
        assertEquals(1, state.col)
        state.moveRow(-1)
        assertEquals(0, state.row)
    }

    @Test
    fun russianLayoutContainsCyrillic() {
        val state = SearchState(initialLang = 2) { emptyList() }
        val letters = state.rows.flatten().filterIsInstance<Key.Ch>().joinToString("") { it.c.toString() }
        assertTrue(letters.contains('й'))
        assertTrue(letters.contains('ё'))
    }
}
