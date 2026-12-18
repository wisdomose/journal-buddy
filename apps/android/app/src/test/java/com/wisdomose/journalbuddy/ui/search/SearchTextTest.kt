package com.wisdomose.journalbuddy.ui.search

import com.wisdomose.journalbuddy.api.models.SearchDto
import com.wisdomose.journalbuddy.api.models.SearchReviewsDto
import com.wisdomose.journalbuddy.api.models.SearchTradesDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SearchTextTest {
    @Test fun `words are letters and digits, lower case, at most eight`() {
        assertEquals(listOf("moved", "stop"), SearchText.words("  Moved   STOP! "))
        assertEquals(listOf("don", "t", "move", "it"), SearchText.words("don't move-it"))
        assertEquals(listOf("eurusd", "2"), SearchText.words("ＥＵＲＵＳＤ #2"))
        assertEquals(8, SearchText.words("a b c d e f g h i j").size)
        assertEquals(emptyList<String>(), SearchText.words("?! …"))
    }

    @Test fun `the kept answer is used only for the same words`() {
        val kept = SearchDto("moved stop", SearchTradesDto(0, emptyList()), SearchReviewsDto(0, emptyList()), emptyList())
        assertSame(kept, SearchText.cachedFor("Moved, stop", kept))
        assertNull(SearchText.cachedFor("moved", kept))
        assertNull(SearchText.cachedFor("", kept))
        assertNull(SearchText.cachedFor("moved stop", null))
    }
}
