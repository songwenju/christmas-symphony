package com.christmaswonderland.symphony.show

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import com.christmaswonderland.symphony.content.BandBinding
import com.christmaswonderland.symphony.content.BandDirector
import com.christmaswonderland.symphony.content.StageBinding
import com.christmaswonderland.symphony.content.buildBandBinding
import com.christmaswonderland.symphony.content.buildStageBinding
import com.christmaswonderland.symphony.content.findDeep
import com.christmaswonderland.symphony.game.Member
import com.christmaswonderland.symphony.game.Phase
import com.christmaswonderland.symphony.game.Voice
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.ui.geometry.Offset3D
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.SpotLightComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Bridges the Android Activity lifecycle into the auto-running show. */
object ShowRuntime {
    @Volatile
    var active: ShowController? = null

    fun onHostPause() {
        active?.onHostPause()
    }

    fun onHostResume() {
        active?.onHostResume()
    }
}

/**
 * Timeline scheduler + animation renderer for the Glowfin-style auto show.
 * Everything is driven by the audio frame clock from [ShowAudio]; the show runs with no user
 * input from launch to automatic close.
 */
class ShowController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onExit: () -> Unit,
) {
    private val audio = ShowAudio(context.applicationContext)
    private var stage: StageBinding? = null
    private var band: BandDirector? = null
    private var drummerGong: DrummerGong? = null
    private var bandBinding: BandBinding? = null
    private var interaction: BandInteraction? = null
    private var effects: ShowEffects? = null
    private var glowPortal: GlowPortal? = null
    private var sky: Entity? = null
    private var skyMaterials = emptyList<UnlitMaterial>()
    private var greeting: Entity? = null
    private var opening: Entity? = null
    private var openingEmblem: Entity? = null
    private var openingLight: Entity? = null
    private var openingMusic: MediaPlayer? = null
    private var fadingOpeningMusic: MediaPlayer? = null
    private var openingMusicFade: Job? = null
    private var hostPaused = false
    private var interactionGuide: Entity? = null
    private var guideDismissed = false
    private var guidePresented = false
    private var audioPrepared = false
    private var started = false
    private var ticker: Job? = null
    private val marks = HashSet<String>()

    private var lastPortalSx = -1f
    private var lastPortalSy = -1f
    private var lastPortalGlow = -1f
    private var lastStarLevel = -1f
    private val orbApplied = FloatArray(3) { -1f }
    private val lastReveal = FloatArray(Member.entries.size) { 0f }
    private val keyTintApplied = FloatArray(3) { -1f }
    private val rimTintApplied = FloatArray(3) { -1f }
    private val warmTintApplied = FloatArray(3) { -1f }
    private var lastKeySweep = Float.NaN
    private val entranceLights = mutableMapOf<Member, Entity>()

    init {
        ShowRuntime.active = this
        startOpeningMusic()
    }

    private fun startOpeningMusic() {
        if (openingMusic != null || started || hostPaused) return
        val player = MediaPlayer()
        openingMusic = player
        try {
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            context.assets.openFd("audio/loading_bed.wav").use { player.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            player.isLooping = true
            player.setVolume(.35f, .35f)
            player.setOnPreparedListener {
                if (openingMusic === it && !started && !hostPaused) {
                    it.start()
                    Log.i(TAG, "opening music started")
                }
            }
            player.setOnErrorListener { _, _, _ -> stopOpeningMusic(); true }
            player.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "opening music unavailable", e)
            stopOpeningMusic()
        }
    }

    private fun stopOpeningMusic() {
        openingMusicFade?.cancel()
        openingMusicFade = null
        fadingOpeningMusic?.release()
        fadingOpeningMusic = null
        openingMusic?.release()
        openingMusic = null
    }

    /** 加载铺底没有旋律句尾；正片开始时短暂重叠，避免硬切或等待额外一小节。 */
    private fun fadeOpeningMusic() {
        val player = openingMusic ?: return
        openingMusic = null
        if (!runCatching { player.isPlaying }.getOrDefault(false)) {
            player.release()
            return
        }
        fadingOpeningMusic = player
        openingMusicFade = scope.launch {
            try {
                val begin = android.os.SystemClock.elapsedRealtime()
                while (isActive) {
                    val progress = ((android.os.SystemClock.elapsedRealtime() - begin) / 400f).coerceIn(0f, 1f)
                    val gain = .35f * (1f - progress) * (1f - progress)
                    if (runCatching { player.setVolume(gain, gain) }.isFailure || progress >= 1f) break
                    delay(16)
                }
            } finally {
                // 暂停或销毁会同步释放；这里仅释放仍属于本次淡出的播放器。
                if (fadingOpeningMusic === player) {
                    fadingOpeningMusic = null
                    player.release()
                }
            }
        }
    }

    internal fun attachOpening(entity: Entity, content: SpatialViewContent) {
        entity.setName("ChristmasOpening")
        entity.components.set(TransformComponent().apply { setPosition(Vector3(0f, .93f, -2.0f)) })
        content.addEntity(entity)
        opening = entity
        entity.enabled = !started
        Log.i(TAG, "opening title visible")
    }

    internal fun attachOpeningEmblem(entity: Entity, content: SpatialViewContent) {
        openingEmblem = entity
        content.addEntity(entity)
        entity.enabled = !started
        openingLight = Entity().apply {
            setName("OpeningEmblemLight")
            components.set(TransformComponent().apply {
                setPosition(Vector3(0f, 2.58f, -1.2f))
                setEulerAngles(EulerAngles(pitch = -50f))
            })
            components.set(SpotLightComponent(Color4(1f, .89f, .70f, 1f), 1400f, 3f, 35f, 55f, false))
            enabled = !started
            content.addEntity(this)
        }
        val transform = requireNotNull(entity.components.get(TransformComponent::class.java))
        scope.launch {
            val begin = android.os.SystemClock.elapsedRealtime()
            while (isActive && !started) {
                val t = (android.os.SystemClock.elapsedRealtime() - begin) / 1000.0
                transform.setPosition(Vector3(0f, 1.58f + .018f*sin(t*1.7).toFloat(), -2.0f))
                transform.setEulerAngles(EulerAngles(yaw = 9f*sin(t*.9).toFloat(), roll = 2f*sin(t*.7).toFloat()))
                delay(33)
            }
            entity.enabled = false
        }
    }

    suspend fun prepareAudio() {
        try {
            withContext(Dispatchers.IO) { audio.load() }
            audioPrepared = true
            Log.i(TAG, "show audio prepared")
            maybeStart()
        } catch (t: Throwable) {
            Log.e(TAG, "show audio prepare failed", t)
        }
    }

    /** Binds the stage GLB (decor + portal + VST + Santa) and the band GLB (four players). */
    internal fun attachPortal(root: Entity, world: Entity) {
        glowPortal = GlowPortal(context.applicationContext, root, world)
    }

    /** 天空独立于门洞世界，保留贴图并用材质透明度淡入。 */
    internal fun attachSky(stageRoot: Entity, content: SpatialViewContent) {
        val dome = stageRoot.findDeep("VST_Sky") ?: return
        val skyRoot = Entity().apply {
            setName("ChristmasDistantSky")
            components.set(TransformComponent())
            enabled = false
        }
        content.addEntity(skyRoot)
        skyRoot.addChild(dome)
        // 主场景的远裁面比门内近；天空球包围观众并保持在可见距离内。
        dome.components.get(TransformComponent::class.java)?.apply {
            setPosition(Vector3(0f, 1.6f, 0f))
            setScaleVector(Vector3(12f, 12f, 12f))
        }
        stageRoot.findDeep("VST_Stars")?.let { skyRoot.addChild(it) }
        skyMaterials = requireNotNull(dome.components.get(ModelComponent::class.java)).materials.map {
            (it as UnlitMaterial).apply {
                setBlendingMode(BlendingMode.FADE)
                setDepthWrite(false)
                setOpacity(0f)
            }
        }
        sky = skyRoot
    }

    internal fun attachGreeting(entity: Entity, content: SpatialViewContent) {
        entity.setName("ChristmasGreeting")
        entity.enabled = false
        if (entity.components.get(TransformComponent::class.java) == null) entity.components.set(TransformComponent())
        content.addEntity(entity)
        greeting = entity
    }

    internal fun attachInteractionGuide(entity: Entity, content: SpatialViewContent) {
        entity.setName("ChristmasInteractionGuide")
        entity.components.set(TransformComponent().apply { setPosition(Vector3(0f, .88f, -1.9f)) })
        content.addEntity(entity)
        interactionGuide = entity
        entity.enabled = false
    }

    internal fun attachStage(stageRoot: Entity, bandRoot: Entity, content: SpatialViewContent, labels: Map<Member, Entity>, chairs: List<Entity>, blindBoxes: Entity) {
        stage = buildStageBinding(stageRoot, withSnow = false)
        val bb = buildBandBinding(bandRoot, stageRoot)
        bandBinding = bb
        if (bb != null) {
            for (member in Member.entries) {
                if (member !in SHOW_MEMBERS) {
                    bb.rigs[member]?.root?.let { setSubtreeVisible(it, false) }
                }
            }
            band = BandDirector(bb, ShowTimeline.BEAT)
            drummerGong = bb.rigs[Member.DRUMS]?.let { DrummerGong(it) }
            for (member in SHOW_MEMBERS) {
                val rig = bb.rigs[member] ?: continue
                val p = rig.basePosition
                val light = Entity().apply {
                    setName("EntranceLight${member.name}")
                    components.set(TransformComponent().apply {
                        setPosition(Vector3(p.x, p.y + 1.65f, p.z + .72f))
                        setEulerAngles(EulerAngles(pitch = -60f, yaw = 0f, roll = 0f))
                    })
                    components.set(SpotLightComponent(Color4(1f,.98f,.96f,1f), 0f, 3f, 18f, 32f, false))
                }
                bandRoot.addChild(light)
                entranceLights[member] = light
            }
            band?.reset()
            interaction = BandInteraction(bandRoot, bb, content, labels, audio, chairs)
            for (member in SHOW_MEMBERS) {
                bb.rigs[member]?.root?.components?.get(TransformComponent::class.java)
                    ?.setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
            }
        }
        val audienceRoot = Entity().apply {
            setName("AudienceCelebration")
            components.set(TransformComponent().apply { setPosition(Vector3(0f, 0f, PortalUnfold.STAGE_DEPTH)) })
        }
        content.addEntity(audienceRoot)
        effects = ShowEffects(stageRoot, audienceRoot, content, blindBoxes)
        Log.i(TAG, "show stage attached: band=${bb != null} members=${bb?.rigs?.keys?.map { it.title }}")
        maybeStart()
    }

    private fun maybeStart() {
        if (!audioPrepared || started || hostPaused || stage == null || effects == null) return
        audio.start()
        fadeOpeningMusic()
        started = true
        marks.clear()
        resetShow()
        ticker = scope.launch { tickLoop() }
        Log.i(TAG, "show started")
    }

    private fun resetShow() {
        glowPortal?.reset()
        guideDismissed = false
        guidePresented = false
        greeting?.enabled = false
        interaction?.reset()
        effects?.reset()
        band?.reset()
        val bb = bandBinding
        if (bb != null) {
            for (member in SHOW_MEMBERS) {
                lastReveal[member.ordinal] = 0f
                bb.rigs[member]?.root?.components?.get(TransformComponent::class.java)
                    ?.setScaleVector(Vector3(0.001f, 0.001f, 0.001f))
            }
        }
        lastPortalSx = -1f
        lastPortalSy = -1f
        lastPortalGlow = -1f
        lastStarLevel = -1f
        orbApplied.fill(-1f)
        keyTintApplied.fill(-1f)
        rimTintApplied.fill(-1f)
        warmTintApplied.fill(-1f)
        lastKeySweep = Float.NaN
        render(0.0)
    }

    private suspend fun tickLoop() {
        while (scope.isActive) {
            val now = audio.positionSeconds()
            render(now)
            if (now >= ShowTimeline.SHOW_END) {
                mark("show end -> closing app", now)
                finishShow()
                break
            }
            delay(16L)
        }
    }

    private fun finishShow() {
        ticker?.cancel()
        ticker = null
        started = false
        audio.stop()
        onExit()
    }

    fun onHostPause() {
        hostPaused = true
        stopOpeningMusic()
        interaction?.reset()
        if (!started) return
        ticker?.cancel()
        ticker = null
        started = false
        audio.stop()
        Log.i(TAG, "paused: show audio stopped")
    }

    fun onHostResume() {
        hostPaused = false
        if (stage == null || !audioPrepared) {
            startOpeningMusic()
            return
        }
        if (started) return
        audio.start()
        fadeOpeningMusic()
        started = true
        marks.clear()
        resetShow()
        ticker = scope.launch { tickLoop() }
        Log.i(TAG, "resumed: show restarted from the beginning")
    }

    fun dispose() {
        stopOpeningMusic()
        interaction?.reset()
        ticker?.cancel()
        ticker = null
        started = false
        audio.release()
        if (ShowRuntime.active === this) ShowRuntime.active = null
    }

    // region timeline rendering

    private fun mark(key: String, now: Double) {
        if (marks.add(key)) Log.i(TAG, "show: $key at ${"%.2f".format(now)}s")
    }

    private fun render(now: Double) {
        opening?.enabled = !started
        openingEmblem?.enabled = !started
        openingLight?.enabled = !started
        val bb = bandBinding
        val sb = stage
        val fx = effects
        if (bb == null || sb == null || fx == null) return

        mark("1 portal opening start", now)
        if (now >= ShowTimeline.PORTAL_OPEN_END) mark("2 portal fully open", now)
        if (now >= ShowTimeline.DRUMMER_IN) mark("3 drummer enters + drum audio", now)
        if (now >= ShowTimeline.BASS_IN) mark("4 bass enters + bass & keys background", now)
        if (now >= ShowTimeline.LEAD_IN) mark("5 lead guitar enters + harmony 2", now)
        if (now >= ShowTimeline.ENSEMBLE_START) mark("6 vocalist enters + full ensemble + snow + santa", now)
        if (now >= ShowTimeline.FINALE_END) mark("7 song complete -> bow", now)
        if (now >= ShowTimeline.GREETING_START) mark("8 colorful Christmas greeting", now)

        val finaleElapsed = (now - ShowTimeline.ENSEMBLE_START).coerceAtLeast(0.0)
        // Music phase clock: stems start looping at DRUMMER_IN, the full song restarts at
        // ENSEMBLE_START. Passing this to BandDirector keeps drum/key/guitar beats locked to
        // the audio waveform instead of the wall clock.
        val musicTime = ShowChoreography.musicTime(now)
        val beatPos = (musicTime % ShowTimeline.BEAT) / ShowTimeline.BEAT
        val pulse = kotlin.math.exp(-beatPos * 4.5).toFloat()
        val climax = ShowChoreography.climax(now)

        val active: Set<Member> = when {
            now < ShowTimeline.DRUMMER_IN -> emptySet()
            now < ShowTimeline.BASS_IN -> setOf(Member.DRUMS)
            now < ShowTimeline.LEAD_IN -> setOf(Member.DRUMS, Member.BASS)
            now < ShowTimeline.ENSEMBLE_START -> setOf(Member.DRUMS, Member.BASS, Member.LEAD_GUITAR)
            else -> SHOW_MEMBERS
        }
        val voices: Set<Voice> = when {
            now < ShowTimeline.DRUMMER_IN -> emptySet()
            now < ShowTimeline.BASS_IN -> setOf(Voice.GOLD)
            now < ShowTimeline.LEAD_IN -> setOf(Voice.GOLD, Voice.BLUE)
            else -> setOf(Voice.GOLD, Voice.BLUE, Voice.RED)
        }
        val phase = if (now >= ShowTimeline.ENSEMBLE_START) Phase.FINALE else Phase.CREATING
        if (now >= ShowTimeline.FINALE_END) {
            if (marks.add("curtain call reset")) {
                interaction?.reset()
                band?.reset()
            }
            val elapsed = now - ShowTimeline.FINALE_END
            val step = (elapsed / .45).toFloat().coerceIn(0f, 1f)
            band?.bow(ShowChoreography.bow(elapsed), step * step * (3f - 2f * step))
        } else band?.update(
            now = musicTime,
            phase = phase,
            applied = voices,
            finaleElapsed = finaleElapsed,
            left = interaction?.muted.orEmpty(),
            active = active,
            drivePortal = false,
            controlled = interaction?.controlled.orEmpty(),
        )
        drummerGong?.update(now)
        updateReveals(now)
        interaction?.update(active.filterTo(mutableSetOf()) {
            now >= enterTime(it) + 0.55 && now < ShowTimeline.FINALE_END
        }, drumKitVisible = now >= ShowTimeline.DRUMMER_REVEAL)
        updatePortal(bb, now, pulse, climax)
        updateWorld(now)
        updateGlow(sb, now, pulse, climax)

        val snowBase = when {
            now < ShowTimeline.ENSEMBLE_START -> 0f
            now < ShowTimeline.ENSEMBLE_START + 1.2 ->
                ((now - ShowTimeline.ENSEMBLE_START) / 1.2).toFloat().coerceIn(0f, 1f) * 0.95f
            now < ShowTimeline.FINALE_END -> 0.95f
            now < ShowTimeline.FINALE_END + 1.0 ->
                (1f - ((now - ShowTimeline.FINALE_END) / 1.0).toFloat().coerceIn(0f, 1f)) * 0.95f
            else -> 0f
        }
        val snowAlpha = (snowBase * (1f + 0.06f * climax)).coerceIn(0f, 1f)
        fx.update(
            now = now,
            snowAlpha = snowAlpha,
            confettiElapsed = now - ShowTimeline.GREETING_START,
            finaleElapsed = finaleElapsed,
            gust = 1f + 0.9f * climax,
        )
        interactionGuide?.let { entity ->
            val start = ShowTimeline.PORTAL_OPEN_END + .35
            if (guidePresented && now >= start + 5.0 && !guideDismissed) {
                guideDismissed = true
            }
            val visible = !guideDismissed && now >= start && now < start + 5.0
            if (visible) guidePresented = true
            if (visible) entity.components.get(TransformComponent::class.java)?.setPosition(
                Vector3(0f, .88f, -1.9f))
            if (entity.enabled != visible) entity.enabled = visible
        }
        greeting?.let { entity ->
            val elapsed = now - ShowTimeline.GREETING_START
            val visible = elapsed >= 0.0 && now < ShowTimeline.SHOW_END
            if (visible) {
                val scale = ShowChoreography.greetingScale(elapsed) * 1.05f
                entity.components.get(TransformComponent::class.java)?.let {
                    it.setScaleVector(Vector3(scale, scale, scale))
                    it.setPosition(Vector3(0f, 1.10f + 0.10f * scale, -1.9f))
                }
            }
            if (entity.enabled != visible) entity.enabled = visible
        }
    }

    /** Pop-in scale for the three performing characters, synced with their entry cues. */
    private fun updateReveals(now: Double) {
        val bb = bandBinding ?: return
        for (member in SHOW_MEMBERS) {
            val rig = bb.rigs[member] ?: continue
            val enterAt = enterTime(member)
            val p = ((now - enterAt) / 0.55).coerceIn(0.0, 1.0)
            val scale: Float = if (p <= 0.0) {
                0.001f
            } else if (p >= 1.0) {
                1f
            } else {
                val c1 = 1.70158f
                val c3 = c1 + 1f
                val q = p.toFloat() - 1f
                (1f + c3 * q * q * q + c1 * q * q).coerceAtLeast(0.02f)
            }
            if (abs(scale - lastReveal[member.ordinal]) > 0.002f) {
                lastReveal[member.ordinal] = scale
                rig.root.components.get(TransformComponent::class.java)
                    ?.setScaleVector(Vector3(scale, scale, scale))
            }
        }
    }

    internal fun attachGiftHint(entity: Entity) { effects?.attachGiftHint(entity) }
    internal fun acceptsGiftTap(entity: Entity) = started && effects?.acceptsGift(entity) == true
    internal fun openGift(entity: Entity?) { if (started) effects?.openGift(entity) }
    internal fun acceptsDrag(entity: Entity) = started && (interaction?.accepts(entity) == true || effects?.acceptsGift(entity) == true)
    internal fun hover(id: Long?) { interaction?.hover(id); effects?.hoverGift(id) }
    internal fun beginDrag(entity: Entity?) {
        if (started && effects?.beginGiftDrag(entity) != true) interaction?.begin(entity)
    }
    internal fun drag(delta: Offset3D) {
        if (effects?.isDraggingGift == true) effects?.dragGift(delta) else interaction?.drag(delta)
    }
    internal fun endDrag(cancel: Boolean = false) {
        if (effects?.endGiftDrag(cancel) != true) interaction?.end(cancel)
    }
    internal fun endGiftPinch(durationMillis: Long) { effects?.endGiftPinch(durationMillis) }

    private fun enterTime(member: Member): Double = when (member) {
        Member.DRUMS -> ShowTimeline.DRUMMER_REVEAL
        Member.BASS -> ShowTimeline.BASS_IN
        Member.LEAD_GUITAR -> ShowTimeline.LEAD_IN
        Member.VOCAL -> ShowTimeline.ENSEMBLE_START
        else -> 0.0
    }

    /** 舞台始终固定；展开由 Glow 原始形变门洞控制。 */
    private fun updateWorld(now: Double) {
        glowPortal?.update(now)
        val cue = ShowChoreography.sky(now)
        skyMaterials.forEach {
            it.setOpacity(cue.opacity)
            // 极光与远景星点烘焙在同一贴图，高潮时统一增强并轻微闪烁。
            it.setBaseColor(Color4(cue.brightness, cue.brightness, cue.brightness, 1f))
        }
        sky?.enabled = cue.opacity > 0f
    }

    /** 传送门圆环随世界展开点亮, 合奏时放大, 副歌高潮再向前推一圈。 */
    private fun updatePortal(bb: BandBinding, now: Double, pulse: Float, climax: Float) {
        val portal = bb.portal ?: return
        val open = easeOutCubic((now / ShowTimeline.PORTAL_OPEN_END).coerceIn(0.0, 1.0)).toFloat()
        var sx = 0.88f + 0.12f * open
        var sy = 0.88f + 0.12f * open
        var glow = 0.30f + 1.20f * open
        if (now >= ShowTimeline.ENSEMBLE_START) {
            val ex = ((now - ShowTimeline.ENSEMBLE_START) / 1.2).coerceIn(0.0, 1.0).toFloat()
            sx += 0.16f * ex
            sy += 0.10f * ex
            glow += 0.15f + 0.25f * pulse
        }
        sx += 0.14f * climax
        sy += 0.09f * climax
        glow += 0.55f * climax
        if (abs(sx - lastPortalSx) > 0.0015f || abs(sy - lastPortalSy) > 0.0015f) {
            lastPortalSx = sx
            lastPortalSy = sy
            portal.components.get(TransformComponent::class.java)?.setScaleVector(Vector3(sx, sy, 1f))
        }
        if (abs(glow - lastPortalGlow) > 0.004f) {
            lastPortalGlow = glow
            val c = Color4(1.0f * glow, 0.78f * glow, 0.34f * glow, 1f)
            for (m in bb.portalRingMaterials) m.setEmissiveColor(c)
        }
    }

    /** Floor halos / riser ring wake up with each player; the tree stars and center halo top it off. */
    private fun updateGlow(sb: StageBinding, now: Double, pulse: Float, climax: Float) {
        val festive = ShowChoreography.festiveLight(now)
        val bulb = (festive / 2.4f).coerceIn(0f, 1f)
        val warmBulb = Color4(bulb, .72f * bulb, .32f * bulb, 1f)
        val redBulb = Color4(bulb, .18f * bulb, .25f * bulb, 1f)
        for (material in sb.festiveGoldMaterials) material.setEmissiveColor(warmBulb)
        for (material in sb.festiveRedMaterials) material.setEmissiveColor(redBulb)
        for ((material, color) in sb.treeColorMaterials) {
            material.setEmissiveColor(Color4(color.red * bulb, color.green * bulb, color.blue * bulb, 1f))
        }
        for ((member, entity) in entranceLights) {
            val age = now - enterTime(member)
            val reveal = (age / .45).toFloat().coerceIn(0f, 1f)
            val intensity = if (member in interaction?.controlled.orEmpty()) 0f else
                reveal * (180f + 320f * kotlin.math.exp(-age.coerceAtLeast(0.0) / 1.25).toFloat())
            entity.components.get(SpotLightComponent::class.java)?.intensity = intensity
        }
        val cue = ShowChoreography.lighting(now)
        if (abs(sb.keyLight.intensity - cue.key) > 4f) sb.keyLight.intensity = cue.key
        if (abs(sb.rimLight.intensity - cue.rim) > 4f) sb.rimLight.intensity = cue.rim
        if (abs(sb.warmLight.intensity - cue.warm) > 4f) sb.warmLight.intensity = cue.warm
        tint(keyTintApplied, cue.keyTint) { sb.keyLight.color = it }
        tint(rimTintApplied, cue.rimTint) { sb.rimLight.color = it }
        tint(warmTintApplied, cue.warmTint) { sb.warmLight.color = it }
        // 副歌时主光左右横扫, 让人物、树和拱门上的高光缓慢移动。
        val sweep = 9f * climax *
            sin((now - ShowChoreography.CLIMAX_START) / 4.0 * PI).toFloat()
        if (lastKeySweep.isNaN() || abs(sweep - lastKeySweep) > 0.15f) {
            lastKeySweep = sweep
            sb.keyLightNode.components.get(TransformComponent::class.java)
                ?.setEulerAngles(EulerAngles(pitch = -48f, yaw = 16f + sweep, roll = 0f))
        }
        val boost = if (now >= ShowTimeline.ENSEMBLE_START) 0.25f * pulse else 0f
        val gold = if (now >= ShowTimeline.DRUMMER_IN) 0.95f else 0.12f
        val blue = if (now >= ShowTimeline.BASS_IN) 0.95f else 0.12f
        val red = if (now >= ShowTimeline.LEAD_IN) 0.95f else 0.12f
        applyOrb(sb, Voice.RED, red + boost + 0.25f * climax)
        applyOrb(sb, Voice.BLUE, blue + boost + 0.25f * climax)
        applyOrb(sb, Voice.GOLD, gold + boost + 0.25f * climax)

        val starLevel = if (now >= ShowTimeline.ENSEMBLE_START) {
            1.15f + 0.45f * pulse + 0.55f * climax
        } else {
            0.20f + 0.08f * sin(now * 2.2).toFloat()
        }
        if (abs(starLevel - lastStarLevel) > 0.004f) {
            lastStarLevel = starLevel
            val base = Color4(1.0f * starLevel, 0.82f * starLevel, 0.42f * starLevel, 1f)
            val emissive = Color4(2.2f * starLevel, 1.8f * starLevel, 0.92f * starLevel, 1f)
            for (m in sb.starMaterials) {
                m.setBaseColor(base)
                m.setEmissiveColor(emissive)
            }
        }
    }

    private inline fun tint(applied: FloatArray, target: FloatArray, set: (Color4) -> Unit) {
        if (abs(target[0] - applied[0]) + abs(target[1] - applied[1]) + abs(target[2] - applied[2]) < 0.02f) return
        applied[0] = target[0]
        applied[1] = target[1]
        applied[2] = target[2]
        set(Color4(target[0], target[1], target[2], 1f))
    }

    private fun applyOrb(sb: StageBinding, voice: Voice, level: Float) {
        if (abs(level - orbApplied[voice.ordinal]) < 0.004f) return
        orbApplied[voice.ordinal] = level
        val mats = sb.voiceOrbMaterials[voice].orEmpty()
        if (mats.isEmpty()) return
        val c = ORB_COLORS[voice.ordinal]
        val base = Color4(c[0] * level, c[1] * level, c[2] * level, 1f)
        val emissive = Color4(c[0] * level * 1.6f, c[1] * level * 1.6f, c[2] * level * 1.6f, 1f)
        for (m in mats) {
            m.setBaseColor(base)
            m.setEmissiveColor(emissive)
        }
    }

    private fun setSubtreeVisible(entity: Entity, visible: Boolean) {
        entity.components.get(ModelComponent::class.java)?.let {
            if (it.isVisible != visible) it.isVisible = visible
        }
        for (child in entity.getChildren()) setSubtreeVisible(child, visible)
    }

    private fun easeOutCubic(x: Double): Double {
        val p = 1.0 - x
        return 1.0 - p * p * p
    }

    // endregion

    companion object {
        private const val TAG = "SymphonyShow"
        private val SHOW_MEMBERS = setOf(Member.DRUMS, Member.BASS, Member.LEAD_GUITAR, Member.VOCAL)
        private val ORB_COLORS = arrayOf(
            floatArrayOf(1.0f, 0.12f, 0.08f),
            floatArrayOf(0.12f, 0.38f, 1.0f),
            floatArrayOf(1.0f, 0.62f, 0.16f),
        )
    }
}
