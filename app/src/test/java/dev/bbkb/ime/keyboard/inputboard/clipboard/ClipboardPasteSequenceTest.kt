package dev.bbkb.ime.keyboard.inputboard.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardPasteSequenceTest {
    private val first = clip(1)
    private val second = clip(2)
    private val third = clip(3)
    private val sequence = ClipboardPasteSequence()

    @Test
    fun positionOnlyChangesAfterSuccessfulPasteAndIgnoresHistoryReordering() {
        sequence.start(listOf(1L, 2L, 3L))
        assertEquals(first, sequence.next(listOf(third, second, first)))
        assertEquals(first, sequence.next(listOf(first, third, second)))

        sequence.pasted(3L)
        assertEquals(first, sequence.next(listOf(third, first, second)))
        sequence.pasted(1L)
        assertEquals(second, sequence.next(listOf(first, third, second)))
        sequence.pasted(2L)

        assertNull(sequence.next(listOf(second, first, third)))
        assertTrue(sequence.isActive)
        sequence.stop()
        assertFalse(sequence.isActive)
    }

    @Test
    fun skipsRemovedEntriesAndNeverAddsNewCopiesToRunningQueue() {
        sequence.start(listOf(1L, 2L))
        assertEquals(second, sequence.next(listOf(third, second)))
        sequence.pasted(2L)
        assertNull(sequence.next(listOf(third, first, second)))

        sequence.start(listOf(3L))
        assertEquals(third, sequence.next(listOf(third, first, second)))
    }

    private fun clip(id: Long) = ClipEntry(id, "clip $id", null, "text/plain", id)
}
