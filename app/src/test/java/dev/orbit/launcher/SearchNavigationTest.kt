package dev.orbit.launcher

import dev.orbit.launcher.ui.Key
import dev.orbit.launcher.ui.SearchState
import dev.orbit.launcher.data.Game
import dev.orbit.launcher.data.GameKind
import dev.orbit.launcher.data.Systems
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

    @Test
    fun customCollectionIsSearchable() {
        val game = Game(
            id = "collection-test",
            title = "Example",
            kind = GameKind.ROM,
            system = "ps2",
            collections = listOf("Favorite Racing"),
        )
        val ranked = SearchState.rank(listOf(game), "racing")
        assertEquals(listOf(game), ranked)
    }

    @Test
    fun searchNavigationMovesToResultsAndBackToKeyboard() {
        val state = SearchState(initialLang = 2) {
            listOf(Game("g", "Need for Speed", GameKind.ROM, "ps2"))
        }
        state.query = "need"
        assertEquals(1, state.results.size)
        state.inResults = true
        state.resultSel = 0
        state.moveRow(-1)
        assertEquals(0, state.row)
    }
}
