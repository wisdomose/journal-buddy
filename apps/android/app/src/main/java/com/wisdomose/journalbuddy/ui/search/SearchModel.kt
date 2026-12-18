package com.wisdomose.journalbuddy.ui.search

import com.wisdomose.journalbuddy.api.models.SearchDto
import java.text.Normalizer

/** What a search is for, read the way the server reads it (`searchWords` in apps/api/src/search). */
object SearchText {
    private val WORD = Regex("[\\p{L}\\p{N}]+")

    /** Letters and digits only, lower case, at most 8 words; none means there is nothing to ask. */
    fun words(q: String): List<String> =
        WORD.findAll(Normalizer.normalize(q, Normalizer.Form.NFKC).lowercase()).map { it.value }.take(8).toList()

    /** Two queries asking the same thing have the same key ("Moved  stop!" and "moved stop"). */
    fun key(q: String): String = words(q).joinToString(" ")

    /** The kept answer when it answers [q]. */
    fun cachedFor(q: String, cached: SearchDto?): SearchDto? = cached?.takeIf { key(q).isNotEmpty() && key(it.q) == key(q) }
}
