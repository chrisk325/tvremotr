package dev.tvremotr.app.remote

import java.text.BreakIterator

/** The edit that turns one text into another when the cursor sits at the end. */
data class TextEdit(val deletions: Int, val insertion: String)

/**
 * Works out how to bring the TV's field from [old] to [new]. The TV can only delete backwards
 * and insert at the cursor, so everything after the first difference is retyped.
 */
fun textEdit(old: String, new: String): TextEdit {
    var common = old.commonPrefixWith(new).length
    // Never leave half a character (an emoji, an accented letter) behind.
    while (common > 0 && !(old.isCharacterBoundary(common) && new.isCharacterBoundary(common))) common--
    return TextEdit(old.substring(common).characterCount(), new.substring(common))
}

private fun String.isCharacterBoundary(index: Int) =
    index == 0 || index == length || BreakIterator.getCharacterInstance().run {
        setText(this@isCharacterBoundary)
        isBoundary(index)
    }

private fun String.characterCount(): Int = BreakIterator.getCharacterInstance().run {
    setText(this@characterCount)
    var count = 0
    while (next() != BreakIterator.DONE) count++
    count
}
