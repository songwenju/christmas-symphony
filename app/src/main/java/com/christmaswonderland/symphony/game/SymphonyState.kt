package com.christmaswonderland.symphony.game

import kotlin.math.floor

/** The three musical voices bound to the three ornaments. */
enum class Voice(val title: String, val colorName: String) {
    RED("钢琴", "红球"),
    BLUE("弦乐", "蓝球"),
    GOLD("打击乐", "金球"),
}

enum class Target { RED, BLUE, GOLD, BELL, GIFT, STAR }

/** The six band members, grouped under the three voices. Order matches the audio stems. */
enum class Member(val title: String, val voice: Voice) {
    VOCAL("主唱", Voice.RED),
    KEYS("键盘手", Voice.RED),
    DRUMS("鼓手", Voice.GOLD),
    BASS("贝斯手", Voice.BLUE),
    RHYTHM_GUITAR("节奏吉他", Voice.BLUE),
    LEAD_GUITAR("主音吉他", Voice.RED),
}

enum class Phase { LOADING, DORMANT, CREATING, FINALE_PENDING, FINALE, FREE_PLAY }

enum class FinaleStage { NONE, CLEANUP, ALL_ON_BAR, PLAYING }

enum class VoiceStatus { LOCKED, ON, OFF, PENDING_ON, PENDING_OFF }

sealed interface TapResult {
    data class VoiceToggled(val voice: Voice, val unlockedNow: Boolean, val allUnlocked: Boolean) : TapResult
    data class MemberToggled(val member: Member, val left: Boolean) : TapResult
    data class BellRung(val acceptedHit: Boolean, val phraseScheduled: Boolean) : TapResult
    data object GiftOpened : TapResult
    data class FinaleRequested(val resume: Set<Voice>) : TapResult
    data class StarLocked(val remaining: Int) : TapResult
    data class Ignored(val reason: String) : TapResult
}

sealed interface TickEvent {
    data class VoicesApplied(val voices: Set<Voice>) : TickEvent
    data class PhraseStarted(val phraseIndex: Int) : TickEvent
    data object FinaleBarStarted : TickEvent
    data object FinaleStarted : TickEvent
    data class FinaleEnded(val restored: Set<Voice>) : TickEvent
}

/**
 * Pure experience rules for the three-act loop. All timing comes from one audio clock in seconds.
 * The presentation layer only forwards taps, ticks the clock and reacts to returned events.
 */
class SymphonyState(
    val beatSeconds: Double = 0.75,
    val barSeconds: Double = 3.0,
    val finaleSeconds: Double = 30.0,
    val bellMinInterval: Double = 0.3,
    val cleanupSeconds: Double = 0.2,
    val phraseCount: Int = 4,
) {
    var phase: Phase = Phase.LOADING
        private set

    var unlockedVoices: Set<Voice> = emptySet()
        private set
    var desiredVoices: Set<Voice> = emptySet()
        private set
    var appliedVoices: Set<Voice> = emptySet()
        private set
    var resumeVoices: Set<Voice> = emptySet()
        private set

    /** Members that temporarily "sneaked away" while their voice stays on. Cleared on voice toggle, finale and reset. */
    var memberLeft: Set<Member> = emptySet()
        private set

    var giftOpened: Boolean = false
        private set
    var muted: Boolean = false
        private set
    var nextPhraseIndex: Int = 0
        private set
    var finaleStage: FinaleStage = FinaleStage.NONE
        private set
    var finaleElapsed: Double = 0.0
        private set
    var finaleStartedAt: Double = -1.0
        private set

    private var pendingVoiceBoundary: Double? = null
    private var pendingPhraseIndex: Int = -1
    private var pendingPhraseAt: Double = -1.0
    private var lastAcceptedBellAt: Double = -100.0
    private var finaleAllOnAt: Double = -1.0
    private var finaleStartAt: Double = -1.0

    val allUnlocked: Boolean get() = unlockedVoices.size == Voice.entries.size
    val hasPendingPhrase: Boolean get() = pendingPhraseIndex >= 0
    val pendingVoiceBoundaryAt: Double? get() = pendingVoiceBoundary
    val pendingPhraseBoundaryAt: Double? get() = if (hasPendingPhrase) pendingPhraseAt else null

    fun onAudioReady() {
        if (phase == Phase.LOADING) phase = Phase.DORMANT
    }

    fun toggleMute(): Boolean {
        muted = !muted
        return muted
    }

    fun voiceStatus(voice: Voice): VoiceStatus {
        if (voice !in unlockedVoices) return VoiceStatus.LOCKED
        val desiredOn = voice in desiredVoices
        val appliedOn = voice in appliedVoices
        return when {
            desiredOn && appliedOn -> VoiceStatus.ON
            !desiredOn && !appliedOn -> VoiceStatus.OFF
            desiredOn -> VoiceStatus.PENDING_ON
            else -> VoiceStatus.PENDING_OFF
        }
    }

    fun tap(target: Target, now: Double): TapResult {
        if (phase == Phase.LOADING) return TapResult.Ignored("尚未就绪")
        if (phase == Phase.FINALE_PENDING || phase == Phase.FINALE) {
            return TapResult.Ignored("演出进行中")
        }
        return when (target) {
            Target.RED -> toggleVoice(Voice.RED, now)
            Target.BLUE -> toggleVoice(Voice.BLUE, now)
            Target.GOLD -> toggleVoice(Voice.GOLD, now)
            Target.BELL -> ringBell(now)
            Target.GIFT -> openGift()
            Target.STAR -> requestFinale(now)
        }
    }

    /**
     * Tapping a band member is a second entry point to the voice rules:
     * locked or switched-off voices behave like tapping their ornament, while an active voice lets
     * the member "sneak away" and come back without touching the bar-boundary voice schedule.
     */
    fun tapMember(member: Member, now: Double): TapResult {
        if (phase == Phase.LOADING) return TapResult.Ignored("尚未就绪")
        if (phase == Phase.FINALE_PENDING || phase == Phase.FINALE) {
            return TapResult.Ignored("演出进行中")
        }
        val voice = member.voice
        if (voice !in unlockedVoices || voice !in desiredVoices) {
            return toggleVoice(voice, now)
        }
        memberLeft = if (member in memberLeft) memberLeft - member else memberLeft + member
        return TapResult.MemberToggled(member, left = member in memberLeft)
    }

    private fun toggleVoice(voice: Voice, now: Double): TapResult {
        val unlockedNow = voice !in unlockedVoices
        if (unlockedNow) {
            unlockedVoices = unlockedVoices + voice
            desiredVoices = desiredVoices + voice
            if (phase == Phase.DORMANT) phase = Phase.CREATING
        } else {
            desiredVoices = if (voice in desiredVoices) desiredVoices - voice else desiredVoices + voice
        }
        // Switching a voice restores all of its members.
        memberLeft = memberLeft.filterTo(LinkedHashSet()) { it.voice != voice }
        // The earliest upcoming bar boundary owns the transition; later toggles in the same bar
        // only update desiredVoices and merge into that single boundary.
        val boundary = nextBarBoundary(now)
        pendingVoiceBoundary = pendingVoiceBoundary?.let { minOf(it, boundary) } ?: boundary
        return TapResult.VoiceToggled(voice, unlockedNow, allUnlocked)
    }

    private fun ringBell(now: Double): TapResult {
        if (now - lastAcceptedBellAt < bellMinInterval) {
            return TapResult.BellRung(acceptedHit = false, phraseScheduled = false)
        }
        lastAcceptedBellAt = now
        val beatBoundary = nextBeatBoundary(now)
        if (hasPendingPhrase && pendingPhraseAt == beatBoundary) {
            // Same beat already holds a phrase reservation: still ring, but do not queue another.
            return TapResult.BellRung(acceptedHit = true, phraseScheduled = false)
        }
        pendingPhraseIndex = nextPhraseIndex
        pendingPhraseAt = beatBoundary
        nextPhraseIndex = (nextPhraseIndex + 1) % phraseCount
        return TapResult.BellRung(acceptedHit = true, phraseScheduled = true)
    }

    private fun openGift(): TapResult {
        if (giftOpened) return TapResult.Ignored("礼物已打开")
        giftOpened = true
        return TapResult.GiftOpened
    }

    private fun requestFinale(now: Double): TapResult {
        if (!allUnlocked) {
            return TapResult.StarLocked(Voice.entries.size - unlockedVoices.size)
        }
        // Snapshot the latest desired combination (including changes not yet applied on a bar).
        resumeVoices = desiredVoices
        memberLeft = emptySet()
        phase = Phase.FINALE_PENDING
        finaleStage = FinaleStage.CLEANUP
        pendingVoiceBoundary = null
        pendingPhraseIndex = -1
        pendingPhraseAt = -1.0
        finaleAllOnAt = nextBarBoundary(now + cleanupSeconds)
        finaleStartAt = -1.0
        return TapResult.FinaleRequested(resumeVoices)
    }

    fun tick(now: Double): List<TickEvent> {
        if (phase == Phase.LOADING) return emptyList()
        val events = ArrayList<TickEvent>(2)
        when (phase) {
            Phase.DORMANT, Phase.CREATING, Phase.FREE_PLAY -> {
                if (hasPendingPhrase && now >= pendingPhraseAt) {
                    events += TickEvent.PhraseStarted(pendingPhraseIndex)
                    pendingPhraseIndex = -1
                    pendingPhraseAt = -1.0
                }
                val boundary = pendingVoiceBoundary
                if (boundary != null && now >= boundary) {
                    pendingVoiceBoundary = null
                    if (appliedVoices != desiredVoices) {
                        appliedVoices = desiredVoices
                        events += TickEvent.VoicesApplied(appliedVoices)
                    }
                }
            }
            Phase.FINALE_PENDING -> {
                if (finaleStage == FinaleStage.CLEANUP && now >= finaleAllOnAt) {
                    appliedVoices = Voice.entries.toSet()
                    finaleStage = FinaleStage.ALL_ON_BAR
                    finaleStartAt = finaleAllOnAt + barSeconds
                    events += TickEvent.FinaleBarStarted
                    events += TickEvent.VoicesApplied(appliedVoices)
                }
                if (finaleStage == FinaleStage.ALL_ON_BAR && now >= finaleStartAt) {
                    phase = Phase.FINALE
                    finaleStage = FinaleStage.PLAYING
                    finaleStartedAt = now
                    finaleElapsed = 0.0
                    events += TickEvent.FinaleStarted
                }
            }
            Phase.FINALE -> {
                finaleElapsed = (now - finaleStartedAt).coerceAtLeast(0.0)
                if (finaleElapsed >= finaleSeconds) {
                    phase = Phase.FREE_PLAY
                    finaleStage = FinaleStage.NONE
                    desiredVoices = resumeVoices
                    appliedVoices = resumeVoices
                    pendingVoiceBoundary = null
                    pendingPhraseIndex = -1
                    pendingPhraseAt = -1.0
                    finaleElapsed = finaleSeconds
                    events += TickEvent.FinaleEnded(resumeVoices)
                }
            }
            Phase.LOADING -> Unit
        }
        return events
    }

    /** Full reset shared by "重新开始" and returning to the foreground. Keeps the mute choice. */
    fun reset() {
        phase = Phase.DORMANT
        unlockedVoices = emptySet()
        desiredVoices = emptySet()
        appliedVoices = emptySet()
        resumeVoices = emptySet()
        memberLeft = emptySet()
        giftOpened = false
        nextPhraseIndex = 0
        finaleStage = FinaleStage.NONE
        finaleElapsed = 0.0
        finaleStartedAt = -1.0
        pendingVoiceBoundary = null
        pendingPhraseIndex = -1
        pendingPhraseAt = -1.0
        lastAcceptedBellAt = -100.0
        finaleAllOnAt = -1.0
        finaleStartAt = -1.0
    }

    fun nextBarBoundary(now: Double): Double = (floor(now / barSeconds) + 1.0) * barSeconds

    fun nextBeatBoundary(now: Double): Double = (floor(now / beatSeconds) + 1.0) * beatSeconds
}
