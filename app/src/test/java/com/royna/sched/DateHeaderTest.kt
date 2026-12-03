package com.royna.sched

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DateHeaderTest {
    private fun shape(w: Int, h: Int, bits: String): Glyph {
        val data = Base64.getDecoder().decode(bits)
        return Glyph(w, h, BooleanArray(w * h) { index ->
            data[index / 8].toInt() and (128 ushr (index % 8)) != 0
        })
    }

    // Binarized date header cells from the original image, without any employee data.
    private val cells = listOf(
        shape(4, 10, "PzMzMzM="),
        shape(5, 10, "dmIRmZjHwA=="),
        shape(6, 11, "+iiCOODjji8A"),
        shape(7, 10, "HHjxZs2TfwwQ"),
        shape(6, 11, "+gg+iDDDiy8A"),
        shape(6, 11, "ezig+yjjjyeA"),
        shape(5, 10, "+MYxGMRjAA=="),
        shape(6, 11, "ciii+yiijycA"),
        shape(6, 11, "eyijjj/Diy+A"),
        shape(12, 11, "APMZ8RMRMRMRMRMRMRMZIPA="),
        shape(11, 10, "MH48wZgzBmDMGYMwZgw="),
        shape(13, 11, "AOGMvEZgIwMYMMMGODGBj4wA"),
        shape(13, 11, "AfGMvEZgIwcYOMBmIzEZjMx8"),
        shape(13, 10, "MPeHjDxhYxsY2MTGfzAxgYA="),
        shape(13, 11, "AfGIPEBj4xEYCMBmAzERjIx4"),
        shape(13, 11, "APGMvERiAx8YyMRmIzERjIw8"),
        shape(12, 10, "Mf8DMDMDMCMGMGMEMMMM"),
        shape(13, 11, "APGIvERiIx8Y2MRmIzEZjIw8"),
        shape(13, 11, "APGMvEZiMxGYzMfmAzERjIx8"),
        shape(12, 11, "cPyZjRCRGRMRYRwRwR+ZAPA="),
        shape(11, 11, "cBkOJ4QxhmDYHgPAfwwBAA=="),
        shape(12, 10, "cOiZiRCBGDMGYMwYwY+f"),
        shape(13, 11, "ceZYo0QQIYcYOYBYIsEfyIB4"),
        shape(13, 11, "cAZDIjgRwYoY0YaYJMP/wQAI"),
        shape(13, 11, "cfZII0AT4ZEYDYBsA8EXzIB4"),
        shape(13, 11, "cPZMo0QSAZ8YyYR4I8EXyIA8"),
        shape(12, 11, "cAyfjBCDGDMCYGwGwE+MAMA="),
        shape(13, 11, "cOZIokQSIZ8YyYR4I8EfyIA8"),
        shape(13, 11, "cOZMo0QSIZEYiYfYA8EXzIB8"),
        shape(12, 11, "8PiZiRCRORORCRiRiRiZ8OA="),
        shape(12, 11, "fARDxPBDHDHDBjRjRjRDfCA=")
    )

    @Test fun readsThePrintedMonthIncludingTightlySpacedPairs() {
        assertEquals((1..31).toList(), cells.map(PrintedText::readDateNumber))
    }

    @Test fun transposedAndMissingColumnsAreNotInferredFromTheirNeighbors() {
        val edited = mutableListOf<Glyph?>().apply { addAll(cells) }
        edited[9] = cells[12]
        edited[12] = cells[9]
        edited[10] = null
        val values = edited.map(PrintedText::readDateNumber)
        assertEquals(listOf(13, null, 12, 10), values.subList(9, 13))
        assertNull(PrintedText.readDateNumber(Glyph(12, 11, BooleanArray(132))))
        assertNull(PrintedText.readDateNumber(Glyph(12, 11, BooleanArray(132) { true })))
    }
}
