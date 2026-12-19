package com.christmaswonderland.symphony.show

import com.christmaswonderland.symphony.game.Member
import org.junit.Assert.*
import org.junit.Test

class SeatAssignmentsTest {
    @Test fun releaseAwayFromChairsReturnsToStageAndResumesPlaying() {
        val s = SeatAssignments()
        s.begin(Member.BASS); s.drop(1)
        s.begin(Member.BASS); s.cancel()
        assertEquals(1, s.seats[Member.BASS])
        s.begin(Member.BASS); s.drop(null)
        assertFalse(s.seats.containsKey(Member.BASS))
        assertFalse(s.muted(Member.BASS))
        s.begin(Member.VOCAL); s.drop(null)
        assertFalse(s.muted(Member.VOCAL))
    }

    @Test fun seatMutesOnlyThatMemberAndStageRestoresIt() {
        val s = SeatAssignments()
        assertTrue(s.begin(Member.DRUMS))
        assertTrue(s.muted(Member.DRUMS))
        assertFalse(s.muted(Member.BASS))
        s.drop(0)
        assertTrue(s.muted(Member.DRUMS))
        s.begin(Member.DRUMS)
        s.drop(null)
        assertFalse(s.muted(Member.DRUMS))
    }

    @Test fun occupiedChairReturnsToStageAndCancelledDragKeepsPreviousSeat() {
        val s = SeatAssignments()
        s.begin(Member.DRUMS); s.drop(0)
        s.begin(Member.BASS); s.drop(1)
        s.begin(Member.BASS); s.cancel()
        assertEquals(1, s.seats[Member.BASS])
        assertTrue(s.muted(Member.BASS))
        s.begin(Member.BASS); s.drop(0)
        assertNull(s.seats[Member.BASS])
        assertEquals(0, s.seats[Member.DRUMS])
        s.begin(Member.VOCAL); s.drop(null)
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
