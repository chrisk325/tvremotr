package dev.tvremotr.app.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class TextSyncTest {
    @Test
    fun `typing at the end inserts just the new text`() {
        assertEquals(TextEdit(0, "c"), textEdit("ab", "abc"))
        assertEquals(TextEdit(0, "hello"), textEdit("", "hello"))
    }

    @Test
    fun `backspace deletes without retyping`() = assertEquals(TextEdit(1, ""), textEdit("abc", "ab"))

    @Test
    fun `an edit in the middle retypes the rest`() = assertEquals(TextEdit(2, "Xc"), textEdit("abc", "aXc"))

    @Test
    fun `unchanged text sends nothing`() = assertEquals(TextEdit(0, ""), textEdit("abc", "abc"))

    @Test
    fun `emoji sharing half their code units are replaced whole`() {
        // 😀 and 😁 have the same high surrogate.
        assertEquals(TextEdit(1, "😁"), textEdit("a😀", "a😁"))
        assertEquals(TextEdit(1, ""), textEdit("a😀", "a"))
    }

    @Test
    fun `adding an accent replaces the letter it combines with`() =
        assertEquals(TextEdit(1, "e\u0301"), textEdit("e", "e\u0301"))
}
