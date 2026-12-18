package com.christmaswonderland.symphony.show

import com.christmaswonderland.symphony.game.Member

/** A drag keeps its previous chair reserved until a valid drop commits. */
internal class SeatAssignments {
    val seats = mutableMapOf<Member, Int>()
    var dragging: Member? = null
        private set

    fun begin(member: Member): Boolean {
        if (dragging != null) return false
        dragging = member
        return true
    }

    fun drop(chair: Int?, onStage: Boolean) {
        val member = dragging ?: return
        if (chair != null && chair in 0..3 && seats.none { it.key != member && it.value == chair }) {
            seats[member] = chair
        } else if (chair == null && onStage) {
            seats.remove(member)
        }
        dragging = null
    }

    fun cancel() { dragging = null }
    fun muted(member: Member) = member in seats || member == dragging
    fun reset() { seats.clear(); dragging = null }
}
