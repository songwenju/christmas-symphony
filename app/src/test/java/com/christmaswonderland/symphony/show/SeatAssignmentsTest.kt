package com.christmaswonderland.symphony.show

import com.christmaswonderland.symphony.game.Member
import org.junit.Assert.*
import org.junit.Test

class SeatAssignmentsTest {
    @Test fun seatMutesOnlyThatMemberAndStageRestoresIt() {
        val s = SeatAssignments()
        assertTrue(s.begin(Member.DRUMS))
        assertTrue(s.muted(Member.DRUMS))
        assertFalse(s.muted(Member.BASS))
        s.drop(0, false)
        assertTrue(s.muted(Member.DRUMS))
        s.begin(Member.DRUMS)
        s.drop(null, true)
        assertFalse(s.muted(Member.DRUMS))
    }

    @Test fun occupiedChairAndCancelledDragKeepPreviousSeat() {
        val s = SeatAssignments()
        s.begin(Member.DRUMS); s.drop(0, false)
        s.begin(Member.BASS); s.drop(1, false)
        s.begin(Member.BASS); s.drop(0, false)
        assertEquals(1, s.seats[Member.BASS])
        s.begin(Member.BASS); s.cancel()
        assertEquals(1, s.seats[Member.BASS])
        assertTrue(s.muted(Member.BASS))
        s.begin(Member.VOCAL); s.drop(null, false)
        assertFalse(s.muted(Member.VOCAL))
        s.reset()
        assertTrue(s.seats.isEmpty())
        assertNull(s.dragging)
    }

    @Test fun secondHandCannotTakeOverAnActiveDrag() {
        val s = SeatAssignments()
        s.begin(Member.DRUMS)
        assertFalse(s.begin(Member.BASS))
        assertEquals(Member.DRUMS, s.dragging)
        s.cancel()
        assertFalse(s.muted(Member.DRUMS))
    }
}
