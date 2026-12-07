package org.vhsfever.tv

import org.junit.Assert.assertEquals
import org.junit.Test

/** A movie on both tape and DVD stands on the shelf as two boxes, each with only its own copies. */
class FormatsTest {
    private fun tape(id: String, media: String?) = Tape(id, "$media", "$id.mp4", "item", 90, emptyList(), media = media, addedAt = id)
    private fun title(vararg tapes: Tape) = Title(key = "tmdb:1", name = "Aliens", year = "1986", poster = null,
        posterIsSuggestion = false, overview = null, shelf = "Store", tapes = tapes.toList())

    @Test fun bothFormatsMakeTwoBoxes() {
        val boxes = Catalog.splitFormats(title(tape("a", "VHS"), tape("b", "DVD"), tape("c", null)))
        assertEquals(listOf("tmdb:1", "tmdb:1|dvd"), boxes.map { it.key })
        assertEquals(listOf("a", "c"), boxes[0].tapes.map { it.fileId })
        assertEquals(listOf("b"), boxes[1].tapes.map { it.fileId })
        assertEquals(listOf(false, true), boxes.map { isDvd(it) })
    }

    @Test fun oneFormatStaysOneBox() {
        assertEquals(1, Catalog.splitFormats(title(tape("a", "VHS"), tape("b", "VHS"))).size)
        assertEquals(1, Catalog.splitFormats(title(tape("a", "DVD"))).size)
    }
}
