package com.christmaswonderland.symphony

import com.christmaswonderland.symphony.game.FinaleStage
import com.christmaswonderland.symphony.game.Member
import com.christmaswonderland.symphony.game.Phase
import com.christmaswonderland.symphony.game.SymphonyState
import com.christmaswonderland.symphony.game.TapResult
import com.christmaswonderland.symphony.game.Target
import com.christmaswonderland.symphony.game.TickEvent
import com.christmaswonderland.symphony.game.Voice
import com.christmaswonderland.symphony.game.VoiceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SymphonyStateTest {

    private fun ready() = SymphonyState().apply { onAudioReady() }

    private fun SymphonyState.unlockAll(t0: Double = 0.1) {
        tap(Target.RED, t0)
        tap(Target.BLUE, t0 + 0.1)
        tap(Target.GOLD, t0 + 0.2)
    }

    /** Runs unlock -> all applied -> star -> all-on bar -> finale -> free play at the given times. */
    private fun SymphonyState.reachFreePlay(unlockAt: Double = 0.1): Double {
        unlockAll(unlockAt)
        tick(3.0)
        val starAt = 3.1
        tap(Target.STAR, starAt)
        tick(6.0)
        tick(9.0)
        tick(39.0)
        return 39.0
    }

    @Test
    fun loadingIgnoresTapsUntilAudioReady() {
        val s = SymphonyState()
        assertEquals(Phase.LOADING, s.phase)
        assertTrue(s.tap(Target.RED, 0.2) is TapResult.Ignored)
        assertTrue(s.tick(100.0).isEmpty())
        s.onAudioReady()
        assertEquals(Phase.DORMANT, s.phase)
        assertTrue(s.tap(Target.RED, 0.2) is TapResult.VoiceToggled)
    }

    @Test
    fun firstVoiceUnlocksImmediatelyButAppliesOnNextBar() {
        val s = ready()
        val r = s.tap(Target.RED, 0.5) as TapResult.VoiceToggled
        assertTrue(r.unlockedNow)
        assertFalse(r.allUnlocked)
        assertEquals(Phase.CREATING, s.phase)
        assertEquals(setOf(Voice.RED), s.unlockedVoices)
        assertEquals(VoiceStatus.PENDING_ON, s.voiceStatus(Voice.RED))
        assertTrue(s.appliedVoices.isEmpty())
        assertTrue(s.tick(2.99).isEmpty())
        assertEquals(listOf(TickEvent.VoicesApplied(setOf(Voice.RED))), s.tick(3.0))
        assertEquals(VoiceStatus.ON, s.voiceStatus(Voice.RED))
    }

    @Test
    fun rapidTogglesMergeIntoOneBoundaryWithFinalSelection() {
        val s = ready()
        s.tap(Target.RED, 0.1)
        s.tap(Target.BLUE, 0.4)
        s.tap(Target.RED, 0.8) // toggles red back off before the boundary
        assertEquals(setOf(Voice.RED, Voice.BLUE), s.unlockedVoices)
        assertEquals(setOf(Voice.BLUE), s.desiredVoices)
        // Red was toggled on then off before ever sounding, so it is simply off (still unlocked).
        assertEquals(VoiceStatus.OFF, s.voiceStatus(Voice.RED))
        assertEquals(VoiceStatus.PENDING_ON, s.voiceStatus(Voice.BLUE))
        val events = s.tick(3.0)
        assertEquals(listOf(TickEvent.VoicesApplied(setOf(Voice.BLUE))), events)
        assertEquals(setOf(Voice.BLUE), s.appliedVoices)
        assertEquals(VoiceStatus.OFF, s.voiceStatus(Voice.RED))
        assertEquals(VoiceStatus.ON, s.voiceStatus(Voice.BLUE))
    }

    @Test
    fun toggleOffAfterAppliedAppliesNextBarAndKeepsUnlock() {
        val s = ready()
        s.tap(Target.RED, 0.2)
        s.tick(3.0)
        s.tap(Target.RED, 3.2)
        assertEquals(VoiceStatus.PENDING_OFF, s.voiceStatus(Voice.RED))
        assertTrue(s.tick(5.9).isEmpty())
        assertEquals(listOf(TickEvent.VoicesApplied(emptySet())), s.tick(6.0))
        assertEquals(setOf(Voice.RED), s.unlockedVoices)
        assertEquals(VoiceStatus.OFF, s.voiceStatus(Voice.RED))
    }

    @Test
    fun togglingBackToAppliedCombinationProducesNoDuplicateEvent() {
        val s = ready()
        s.tap(Target.RED, 0.2)
        s.tick(3.0)
        s.tap(Target.RED, 3.2)
        s.tap(Target.RED, 3.4)
        assertEquals(setOf(Voice.RED), s.desiredVoices)
        assertTrue(s.tick(6.0).isEmpty())
        assertNull(s.pendingVoiceBoundaryAt)
        assertEquals(VoiceStatus.ON, s.voiceStatus(Voice.RED))
    }

    @Test
    fun starStaysLockedUntilAllThreeVoicesUnlockedAndNeverAutoStarts() {
        val s = ready()
        assertEquals(TapResult.StarLocked(3), s.tap(Target.STAR, 0.5))
        s.tap(Target.RED, 0.6)
        assertEquals(TapResult.StarLocked(2), s.tap(Target.STAR, 0.7))
        s.tap(Target.BLUE, 0.8)
        assertEquals(TapResult.StarLocked(1), s.tap(Target.STAR, 0.9))
        val third = s.tap(Target.GOLD, 1.0) as TapResult.VoiceToggled
        assertTrue(third.unlockedNow)
        assertTrue(third.allUnlocked)
        s.tick(3.0)
        assertTrue(s.tick(12.0).isEmpty())
        assertTrue(s.tick(60.0).isEmpty())
        assertEquals(Phase.CREATING, s.phase)
    }

    @Test
    fun starSnapshotsPendingSelectionAndRunsCleanupBarFinaleFreePlay() {
        val s = ready()
        s.tap(Target.RED, 0.2)
        s.tick(3.0)
        s.tap(Target.BLUE, 3.1)
        s.tap(Target.GOLD, 3.2)
        s.tap(Target.RED, 3.3) // red off is still pending
        assertEquals(setOf(Voice.BLUE, Voice.GOLD), s.desiredVoices)
        assertEquals(setOf(Voice.RED), s.appliedVoices)

        val star = s.tap(Target.STAR, 3.5) as TapResult.FinaleRequested
        assertEquals(setOf(Voice.BLUE, Voice.GOLD), star.resume)
        assertEquals(Phase.FINALE_PENDING, s.phase)
        assertEquals(FinaleStage.CLEANUP, s.finaleStage)
        assertNull(s.pendingVoiceBoundaryAt)

        assertTrue(s.tick(5.9).isEmpty())
        val barEvents = s.tick(6.0)
        assertEquals(
            listOf(TickEvent.FinaleBarStarted, TickEvent.VoicesApplied(Voice.entries.toSet())),
            barEvents,
        )
        assertEquals(Phase.FINALE_PENDING, s.phase)
        assertEquals(FinaleStage.ALL_ON_BAR, s.finaleStage)
        assertTrue(s.tick(8.99).isEmpty())
        assertEquals(listOf(TickEvent.FinaleStarted), s.tick(9.0))
        assertEquals(Phase.FINALE, s.phase)
        assertEquals(0.0, s.finaleElapsed, 0.0001)

        // Scene inputs are closed during the finale.
        assertTrue(s.tap(Target.RED, 10.0) is TapResult.Ignored)
        assertTrue(s.tap(Target.BELL, 10.0) is TapResult.Ignored)
        assertTrue(s.tap(Target.GIFT, 10.0) is TapResult.Ignored)
        assertTrue(s.tap(Target.STAR, 10.0) is TapResult.Ignored)
        assertFalse(s.giftOpened)

        assertTrue(s.tick(38.99).isEmpty())
        assertEquals(29.99, s.finaleElapsed, 0.0001)
        assertEquals(listOf(TickEvent.FinaleEnded(setOf(Voice.BLUE, Voice.GOLD))), s.tick(39.0))
        assertEquals(Phase.FREE_PLAY, s.phase)
        assertEquals(setOf(Voice.BLUE, Voice.GOLD), s.appliedVoices)
        assertEquals(setOf(Voice.BLUE, Voice.GOLD), s.desiredVoices)
        assertEquals(VoiceStatus.OFF, s.voiceStatus(Voice.RED))
        assertEquals(VoiceStatus.ON, s.voiceStatus(Voice.BLUE))
        assertEquals(VoiceStatus.ON, s.voiceStatus(Voice.GOLD))
    }

    @Test
    fun allOffCombinationCanStartFinaleAndIsRestoredThenCanStartAgain() {
        val s = ready()
        s.unlockAll()
        s.tick(3.0)
        s.tap(Target.RED, 3.1)
        s.tap(Target.BLUE, 3.2)
        s.tap(Target.GOLD, 3.3)
        s.tick(6.0)
        assertTrue(s.appliedVoices.isEmpty())
        val star = s.tap(Target.STAR, 6.1) as TapResult.FinaleRequested
        assertTrue(star.resume.isEmpty())
        assertTrue(s.tick(9.0).contains(TickEvent.FinaleBarStarted))
        assertEquals(listOf(TickEvent.FinaleStarted), s.tick(12.0))
        assertEquals(listOf(TickEvent.FinaleEnded(emptySet())), s.tick(42.0))
        assertEquals(Phase.FREE_PLAY, s.phase)
        assertTrue(s.appliedVoices.isEmpty())
        assertTrue(s.desiredVoices.isEmpty())
        val again = s.tap(Target.STAR, 42.1) as TapResult.FinaleRequested
        assertTrue(again.resume.isEmpty())
        assertEquals(Phase.FINALE_PENDING, s.phase)
    }

    @Test
    fun freePlayKeepsScenePlayableAndSupportsAnotherFinaleWithNewSnapshot() {
        val s = ready()
        val freeAt = s.reachFreePlay()
        assertTrue(s.tap(Target.BELL, freeAt + 0.5) is TapResult.BellRung)
        assertEquals(TapResult.GiftOpened, s.tap(Target.GIFT, freeAt + 0.6))
        s.tap(Target.RED, freeAt + 0.7) // toggle red off in free play
        assertEquals(VoiceStatus.PENDING_OFF, s.voiceStatus(Voice.RED))
        assertTrue(s.tick(42.0).contains(TickEvent.VoicesApplied(setOf(Voice.BLUE, Voice.GOLD))))
        val again = s.tap(Target.STAR, 42.1) as TapResult.FinaleRequested
        assertEquals(setOf(Voice.BLUE, Voice.GOLD), again.resume)
        assertTrue(s.giftOpened)
    }

    @Test
    fun bellCyclesFourPhrasesWithOneReservationPerBeat() {
        val s = ready()
        val first = s.tap(Target.BELL, 0.1) as TapResult.BellRung
        assertTrue(first.acceptedHit)
        assertTrue(first.phraseScheduled)
        assertEquals(0.75, s.pendingPhraseBoundaryAt!!, 0.0001)
        assertEquals(1, s.nextPhraseIndex)
        assertTrue(s.tick(0.74).isEmpty())
        assertEquals(listOf(TickEvent.PhraseStarted(0)), s.tick(0.75))

        val second = s.tap(Target.BELL, 0.8) as TapResult.BellRung
        assertTrue(second.acceptedHit && second.phraseScheduled)
        assertEquals(1.5, s.pendingPhraseBoundaryAt!!, 0.0001)
        assertEquals(2, s.nextPhraseIndex)

        // Valid hit (>= 0.3 s) in the same beat: sound accepted, but no extra phrase or index advance.
        val sameBeat = s.tap(Target.BELL, 1.2) as TapResult.BellRung
        assertTrue(sameBeat.acceptedHit)
        assertFalse(sameBeat.phraseScheduled)
        assertEquals(2, s.nextPhraseIndex)

        // Too fast: rejected for sound and phrase.
        val tooFast = s.tap(Target.BELL, 1.45) as TapResult.BellRung
        assertFalse(tooFast.acceptedHit)
        assertFalse(tooFast.phraseScheduled)
        assertEquals(listOf(TickEvent.PhraseStarted(1)), s.tick(1.5))

        s.tap(Target.BELL, 2.3)
        assertEquals(listOf(TickEvent.PhraseStarted(2)), s.tick(3.0))
        s.tap(Target.BELL, 3.1)
        assertEquals(listOf(TickEvent.PhraseStarted(3)), s.tick(3.75))
        s.tap(Target.BELL, 4.1)
        assertEquals(listOf(TickEvent.PhraseStarted(0)), s.tick(4.5))
    }

    @Test
    fun starRequestCancelsPendingBellReservation() {
        val s = ready()
        s.unlockAll()
        s.tick(3.0)
        s.tap(Target.BELL, 3.1) // reserves phrase at 3.75
        assertEquals(3.75, s.pendingPhraseBoundaryAt!!, 0.0001)
        assertTrue(s.tap(Target.STAR, 3.2) is TapResult.FinaleRequested)
        assertFalse(s.hasPendingPhrase)
        assertTrue(s.tick(3.75).isEmpty())
        val bar = s.tick(6.0)
        assertEquals(
            listOf(TickEvent.FinaleBarStarted, TickEvent.VoicesApplied(Voice.entries.toSet())),
            bar,
        )
    }

    @Test
    fun giftOpensOncePerRoundAndResets() {
        val s = ready()
        assertEquals(TapResult.GiftOpened, s.tap(Target.GIFT, 0.2))
        assertTrue(s.giftOpened)
        assertTrue(s.tap(Target.GIFT, 0.4) is TapResult.Ignored)
        s.reset()
        assertFalse(s.giftOpened)
        assertEquals(TapResult.GiftOpened, s.tap(Target.GIFT, 0.6))
    }

    @Test
    fun muteSurvivesResetAndResetClearsProgressAndScheduledWork() {
        val s = ready()
        s.tap(Target.RED, 0.2)
        s.tap(Target.GIFT, 0.3)
        s.tap(Target.BELL, 0.4)
        assertTrue(s.toggleMute())
        s.reset()
        assertEquals(Phase.DORMANT, s.phase)
        assertTrue(s.unlockedVoices.isEmpty())
        assertTrue(s.desiredVoices.isEmpty())
        assertTrue(s.appliedVoices.isEmpty())
        assertFalse(s.giftOpened)
        assertEquals(0, s.nextPhraseIndex)
        assertTrue(s.muted)
        assertNull(s.pendingVoiceBoundaryAt)
        assertNull(s.pendingPhraseBoundaryAt)
        assertTrue(s.tick(100.0).isEmpty())
        assertFalse(s.toggleMute())
        assertFalse(s.muted)
    }

    @Test
    fun resetDuringFinaleDoesNotResurrectOldPerformance() {
        val s = ready()
        s.unlockAll()
        s.tick(3.0)
        s.tap(Target.STAR, 3.1)
        s.tick(6.0)
        s.tick(9.0)
        assertEquals(Phase.FINALE, s.phase)
        s.reset()
        assertEquals(Phase.DORMANT, s.phase)
        assertTrue(s.tick(39.0).isEmpty())
        assertTrue(s.appliedVoices.isEmpty())
        assertEquals(VoiceStatus.LOCKED, s.voiceStatus(Voice.RED))
    }

    @Test
    fun allSixFirstUnlockOrdersUnlockStar() {
        val orders = listOf(
            listOf(Target.RED, Target.BLUE, Target.GOLD),
            listOf(Target.RED, Target.GOLD, Target.BLUE),
            listOf(Target.BLUE, Target.RED, Target.GOLD),
            listOf(Target.BLUE, Target.GOLD, Target.RED),
            listOf(Target.GOLD, Target.RED, Target.BLUE),
            listOf(Target.GOLD, Target.BLUE, Target.RED),
        )
        for (order in orders) {
            val s = ready()
            s.tap(order[0], 0.1)
            s.tap(order[1], 0.2)
            val last = s.tap(order[2], 0.3) as TapResult.VoiceToggled
            assertTrue(last.allUnlocked)
            assertTrue(s.allUnlocked)
            assertTrue(s.tap(Target.STAR, 0.4) is TapResult.FinaleRequested)
        }
    }

    @Test
    fun tappingLockedMemberUnlocksTheirVoiceLikeTappingOrnament() {
        val s = ready()
        val r = s.tapMember(Member.BASS, 0.4) as TapResult.VoiceToggled
        assertEquals(Voice.BLUE, r.voice)
        assertTrue(r.unlockedNow)
        assertEquals(setOf(Voice.BLUE), s.unlockedVoices)
        assertEquals(VoiceStatus.PENDING_ON, s.voiceStatus(Voice.BLUE))
        assertTrue(s.memberLeft.isEmpty())
    }

    @Test
    fun tappingActiveMemberLetsThemSneakAwayAndComeBackImmediately() {
        val s = ready()
        s.unlockAll()
        s.tick(3.0)
        assertEquals(VoiceStatus.ON, s.voiceStatus(Voice.BLUE))

        val left = s.tapMember(Member.BASS, 4.0) as TapResult.MemberToggled
        assertTrue(left.left)
        assertEquals(setOf(Member.BASS), s.memberLeft)
        // The voice itself stays on; only the member is muted.
        assertEquals(VoiceStatus.ON, s.voiceStatus(Voice.BLUE))
        assertEquals(setOf(Voice.RED, Voice.BLUE, Voice.GOLD), s.appliedVoices)

        val back = s.tapMember(Member.BASS, 4.2) as TapResult.MemberToggled
        assertFalse(back.left)
        assertTrue(s.memberLeft.isEmpty())
    }

    @Test
    fun tappingMemberOfSwitchedOffVoiceTurnsTheVoiceBackOnAndClearsLeavers() {
        val s = ready()
        s.unlockAll()
        s.tick(3.0)
        s.tapMember(Member.BASS, 4.0) // BASS leaves
        assertEquals(setOf(Member.BASS), s.memberLeft)
        s.tap(Target.BLUE, 4.2) // switch blue voice off (applies next bar)
        assertTrue(s.memberLeft.isEmpty())
        s.tick(6.0)
        assertEquals(VoiceStatus.OFF, s.voiceStatus(Voice.BLUE))

        val r = s.tapMember(Member.BASS, 6.2) as TapResult.VoiceToggled
        assertEquals(Voice.BLUE, r.voice)
        assertFalse(r.unlockedNow)
        assertEquals(VoiceStatus.PENDING_ON, s.voiceStatus(Voice.BLUE))
        assertTrue(s.memberLeft.isEmpty())
    }

    @Test
    fun togglingVoiceClearsOnlyItsOwnLeavers() {
        val s = ready()
        s.unlockAll()
        s.tick(3.0)
        s.tapMember(Member.VOCAL, 4.0)
        s.tapMember(Member.BASS, 4.1)
        assertEquals(setOf(Member.VOCAL, Member.BASS), s.memberLeft)
        s.tap(Target.RED, 4.2) // toggles red off; blue leaver stays
        assertEquals(setOf(Member.BASS), s.memberLeft)
    }

    @Test
    fun finaleRequestBringsEveryoneBackAndResetClearsLeavers() {
        val s = ready()
        s.unlockAll()
        s.tick(3.0)
        s.tapMember(Member.DRUMS, 4.0)
        assertEquals(setOf(Member.DRUMS), s.memberLeft)
        assertTrue(s.tap(Target.STAR, 4.2) is TapResult.FinaleRequested)
        assertTrue(s.memberLeft.isEmpty())

        s.tick(6.0)
        s.tick(9.0)
        assertEquals(Phase.FINALE, s.phase)
        // Members are locked out during the finale.
        assertTrue(s.tapMember(Member.DRUMS, 10.0) is TapResult.Ignored)

        s.tick(39.0)
        assertEquals(Phase.FREE_PLAY, s.phase)
        s.tapMember(Member.KEYS, 39.2)
        assertEquals(setOf(Member.KEYS), s.memberLeft)
        s.reset()
        assertTrue(s.memberLeft.isEmpty())
    }

    @Test
    fun tappingLeftMemberDuringFinalePendingIsIgnored() {
        val s = ready()
        s.unlockAll()
        s.tick(3.0)
        s.tapMember(Member.LEAD_GUITAR, 4.0)
        s.tap(Target.STAR, 4.1)
        assertTrue(s.memberLeft.isEmpty())
        assertTrue(s.tapMember(Member.LEAD_GUITAR, 4.2) is TapResult.Ignored)
        assertTrue(s.memberLeft.isEmpty())
    }
}
