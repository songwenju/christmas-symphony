package com.christmaswonderland.symphony.content

import android.content.Context
import android.util.Log
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.christmaswonderland.symphony.audio.SymphonyAudio
import com.christmaswonderland.symphony.game.Member
import com.christmaswonderland.symphony.game.Phase
import com.christmaswonderland.symphony.game.SymphonyState
import com.christmaswonderland.symphony.game.TapResult
import com.christmaswonderland.symphony.game.Target
import com.christmaswonderland.symphony.game.TickEvent
import com.christmaswonderland.symphony.game.Voice
import com.christmaswonderland.symphony.game.VoiceStatus
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.ShapeResource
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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Snapshot consumed by the spatial HUD panel. */
data class HudModel(
    val phase: Phase = Phase.LOADING,
    val hint: String = "正在搭建圣诞舞台…",
    val statuses: List<VoiceStatus> = List(3) { VoiceStatus.LOCKED },
    val muted: Boolean = false,
    val message: String? = null,
    val finaleSecondsLeft: Int? = null,
)

/** Bridges the Android Activity lifecycle into the running Compose session. */
object SymphonyRuntime {
    @Volatile
    var active: SymphonySession? = null

    fun onHostPause() {
        active?.onHostPause()
    }

    fun onHostResume() {
        active?.onHostResume()
    }
}

internal class SnowFlake(
    val entity: Entity,
    val baseX: Float,
    val baseZ: Float,
    val y0: Float,
    val speed: Float,
    val sway: Float,
    val phase: Float,
    val swirl: Float,
)

/** Runtime bindings for the band stage GLB: interactive props, glow materials and snow. */
internal class StageBinding(
    val hitEntities: Map<String, Entity>,
    val voiceOrbs: Map<Voice, Entity>,
    val voiceOrbMaterials: Map<Voice, List<PhysicallyBasedMaterial>>,
    val starMaterials: List<PhysicallyBasedMaterial>,
    val bellSwing: Entity?,
    val lidPivot: Entity?,
    val snowFlakes: List<SnowFlake>,
    val keyLightNode: Entity,
    val keyLight: DirectionalLightComponent,
    val rimLight: DirectionalLightComponent,
    val warmLight: PointLightComponent,
    val festiveGoldMaterials: List<PhysicallyBasedMaterial>,
    val festiveRedMaterials: List<PhysicallyBasedMaterial>,
    val treeColorMaterials: List<Pair<PhysicallyBasedMaterial, Color4>>,
)

private const val SNOW_MIN_Y = 0.05f
private const val SNOW_HEIGHT = 5.6f

private const val TAG = "Symphony"

private val ORB_COLORS = arrayOf(
    floatArrayOf(1.0f, 0.12f, 0.08f),
    floatArrayOf(0.12f, 0.38f, 1.0f),
    floatArrayOf(1.0f, 0.62f, 0.16f),
)

/** 新舞台的灯光节点映射: 鼓手台金环 / 贝斯左位光环 / 主音右位光环。 */
private fun orbNodes(voice: Voice): List<String> = when (voice) {
    Voice.RED -> listOf("FloorHalo2", "FloorHaloSoft2")
    Voice.BLUE -> listOf("FloorHalo0", "FloorHaloSoft0")
    Voice.GOLD -> listOf("RiserRing", "RiserRingGlow")
}

/** 树顶星星 + 主唱位中央光环: 全员合奏 (主唱入场) 时一起点亮。 */
private val STAR_NODES = listOf("TreeL_Top", "TreeR_Top", "FloorHalo1", "FloorHaloSoft1")

private fun hitName(voice: Voice): String = when (voice) {
    Voice.RED -> "HitRed"
    Voice.BLUE -> "HitBlue"
    Voice.GOLD -> "HitGold"
}

internal fun Entity.findDeep(name: String): Entity? {
    if (getName() == name) return this
    for (child in getChildren()) {
        child.findDeep(name)?.let { return it }
    }
    return null
}

internal fun Entity.collectPbrMaterials(out: MutableList<PhysicallyBasedMaterial>) {
    val model = components.get(ModelComponent::class.java)
    if (model != null) {
        for (material in model.materials) {
            if (material is PhysicallyBasedMaterial) out += material
        }
    }
    for (child in getChildren()) child.collectPbrMaterials(out)
}

private fun Entity.positionOrNull(): Vector3? = components.get(TransformComponent::class.java)?.position

private fun Entity.addHitProxy(name: String, x: Float, y: Float, z: Float, radius: Float): Entity {
    val proxy = Entity().apply {
        setName(name)
        components.set(TransformComponent().apply { setPosition(Vector3(x, y, z)) })
        components.set(InteractableComponent())
        components.set(
            CollisionComponent(
                collisionShape = listOf(ShapeResource.createSphere(radius)),
                physicsMaterial = PhysicsMaterialResource(),
            )
        )
    }
    addChild(proxy)
    return proxy
}

private fun Entity.addLight(name: String, pitch: Float, yaw: Float, color: Color4, intensity: Float) {
    val light = Entity().apply {
        setName(name)
        components.set(TransformComponent().apply { setEulerAngles(EulerAngles(pitch = pitch, yaw = yaw, roll = 0f)) })
        components.set(DirectionalLightComponent(color, intensity, false))
    }
    addChild(light)
}

private fun Entity.addPointLight(name: String, pos: Vector3, color: Color4, lumens: Float, radius: Float) {
    val light = Entity().apply {
        setName(name)
        components.set(TransformComponent().apply { setPosition(pos) })
        components.set(PointLightComponent(color, lumens, radius))
    }
    addChild(light)
}

private fun Entity.addSnowField(count: Int): List<SnowFlake> {
    val smallMesh = MeshResource.createSphere(0.011f)
    val largeMesh = MeshResource.createSphere(0.016f)
    val material = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setBaseColor(Color4(0.94f, 0.97f, 1.0f, 1f))
    }
    val rnd = java.util.Random(20261217L)
    val flakes = ArrayList<SnowFlake>(count)
    repeat(count) { index ->
        val x = -4.4f + rnd.nextFloat() * 8.8f
        val z = -4.6f + rnd.nextFloat() * 6.0f
        val y0 = rnd.nextFloat() * SNOW_HEIGHT
        val speed = 0.35f + rnd.nextFloat() * 0.45f
        val sway = 0.10f + rnd.nextFloat() * 0.28f
        val phase = rnd.nextFloat() * 6.2831853f
        val swirl = 0.5f + rnd.nextFloat() * 0.9f
        val mesh = if (index % 4 == 0) largeMesh else smallMesh
        val entity = Entity().apply {
            setName("SnowFlake$index")
            components.set(TransformComponent().apply { setPosition(Vector3(x, SNOW_MIN_Y + y0, z)) })
            components.set(ModelComponent(mesh, material))
        }
        addChild(entity)
        flakes += SnowFlake(entity, x, z, y0, speed, sway, phase, swirl)
    }
    return flakes
}

/**
 * Binds the stage GLB to gameplay: hit proxies for the three voice orbs, bell, gift and star,
 * glow materials, stage lighting and falling snow. Must run on the main thread after the GLB
 * entity has been added to the content.
 */
internal fun buildStageBinding(root: Entity, withSnow: Boolean = true): StageBinding {
    // 背景板保留在门内，远景天空由 ShowController 独立放到门洞外。
    if (root.findDeep("Stage_Backdrop") == null) {
        root.addChild(Entity().apply {
            setName("Stage_Backdrop")
            components.set(TransformComponent().apply { setPosition(Vector3(0f, 1.55f, -3.08f)) })
            components.set(ModelComponent(
                MeshResource.createBox(Vector3(8.2f, 3.10f, 0.08f)),
                UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                    setBaseColor(Color4(0.025f, 0.04f, 0.09f, 1f))
                    setApplyToneMapping(false)
                },
            ))
        })
    }
    val hits = mutableMapOf<String, Entity>()
    val orbs = LinkedHashMap<Voice, Entity>()
    val orbMaterials = LinkedHashMap<Voice, List<PhysicallyBasedMaterial>>()
    for (voice in Voice.entries) {
        val mats = mutableListOf<PhysicallyBasedMaterial>()
        var anchor: Entity? = null
        for (nodeName in orbNodes(voice)) {
            val node = root.findDeep(nodeName) ?: continue
            if (anchor == null) anchor = node
            node.collectPbrMaterials(mats)
        }
        if (mats.isEmpty()) continue
        orbMaterials[voice] = mats
        anchor?.let { orbs[voice] = it }
        anchor?.positionOrNull()?.let { pos ->
            hits[hitName(voice)] = root.addHitProxy(hitName(voice), pos.x, pos.y, pos.z, 0.20f)
        }
    }

    val starMaterials = mutableListOf<PhysicallyBasedMaterial>()
    for (nodeName in STAR_NODES) root.findDeep(nodeName)?.collectPbrMaterials(starMaterials)
    val festiveGold = mutableListOf<PhysicallyBasedMaterial>()
    val festiveRed = mutableListOf<PhysicallyBasedMaterial>()
    val treeColors = mutableListOf<Pair<PhysicallyBasedMaterial, Color4>>()
    for (tree in listOf("BigTreeL", "BigTreeR")) {
        root.findDeep("${tree}_TreeLamp")?.collectPbrMaterials(festiveGold)
        root.findDeep("${tree}_TreeStar")?.collectPbrMaterials(festiveGold)
        for ((name, color) in listOf(
            "Red" to Color4(1f, .12f, .20f, 1f),
            "Green" to Color4(.15f, 1f, .38f, 1f),
            "Cyan" to Color4(.15f, .70f, 1f, 1f),
            "Violet" to Color4(.65f, .25f, 1f, 1f),
        )) {
            val materials = mutableListOf<PhysicallyBasedMaterial>()
            root.findDeep("${tree}_TreeLamp$name")?.collectPbrMaterials(materials)
            treeColors += materials.map { it to color }
        }
    }
    for (row in 0..1) for (bulb in 0..8) {
        root.findDeep("GarlandBulb${row}_$bulb")
            ?.collectPbrMaterials(if (bulb % 2 == 0) festiveGold else festiveRed)
    }
    for (bulb in 0..24) root.findDeep("WallBulb$bulb")?.collectPbrMaterials(festiveGold)
    root.findDeep("TreeL_Top")?.positionOrNull()?.let {
        hits["HitStar"] = root.addHitProxy("HitStar", it.x, it.y, it.z, 0.32f)
    }

    val bellAnchor = root.findDeep("Stage_Bell")
    val bellSwing = root.findDeep("BellSwing")
    bellAnchor?.positionOrNull()?.let {
        hits["HitBell"] = root.addHitProxy("HitBell", it.x, it.y, it.z, 0.26f)
    }

    val giftAnchor = root.findDeep("Stage_Gift")
    val lidPivot = root.findDeep("LidPivot")
    giftAnchor?.positionOrNull()?.let {
        hits["HitGift"] = root.addHitProxy("HitGift", it.x, it.y + 0.04f, it.z, 0.34f)
    }

    // Warm key + cool fill + front fill so PBR materials read in Full Space.
    root.addLight("KeyLight", pitch = -48f, yaw = 16f, color = Color4(1f, 0.92f, 0.82f, 1f), intensity = 1500f)
    root.addLight("CoolFillLight", pitch = -28f, yaw = 148f, color = Color4(0.52f, 0.68f, 1f, 1f), intensity = 520f)
    root.addLight("FrontFillLight", pitch = -10f, yaw = 0f, color = Color4(0.98f, 0.95f, 0.92f, 1f), intensity = 180f)
    root.addPointLight("StageWarmGlow", Vector3(0f, 1.5f, -2.2f), Color4(1f, 0.78f, 0.5f, 1f), 1100f, 6f)
    root.addPointLight("StageFrontGlow", Vector3(0f, 0.8f, -0.9f), Color4(0.75f, 0.82f, 1f, 1f), 240f, 4f)

    val snowFlakes = if (withSnow) root.addSnowField(170) else emptyList()

    Log.i(
        TAG,
        "stage bound: orbs=${orbs.keys} orbMats=${orbMaterials.mapValues { it.value.size }} " +
            "starMats=${starMaterials.size} bell=${bellAnchor != null}/${bellSwing != null} " +
            "gift=${giftAnchor != null}/${lidPivot != null} hits=${hits.keys} snowFlakes=${snowFlakes.size}",
    )
    val keyNode = requireNotNull(root.findDeep("KeyLight"))
    return StageBinding(hits, orbs, orbMaterials, starMaterials, bellSwing, lidPivot, snowFlakes,
        keyNode,
        keyNode.components.get(DirectionalLightComponent::class.java)!!,
        root.findDeep("CoolFillLight")!!.components.get(DirectionalLightComponent::class.java)!!,
        root.findDeep("StageWarmGlow")!!.components.get(PointLightComponent::class.java)!!,
        festiveGold, festiveRed, treeColors)
}

class SymphonySession(
    context: Context,
    private val scope: CoroutineScope,
    private val onExit: () -> Unit,
) {
    val state = SymphonyState()
    private val audio = SymphonyAudio(context.applicationContext)
    val hud: MutableState<HudModel> = mutableStateOf(HudModel())

    private var binding: StageBinding? = null
    private var band: BandDirector? = null
    private var audioPrepared = false
    private var started = false
    private var ticker: Job? = null

    private var transientMessage: String? = null
    private var messageAt: Double = -100.0

    private val orbLevel = FloatArray(3)
    private val orbApplied = FloatArray(3) { -1f }
    private var starLevel = 0.15f
    private var starApplied = -1f
    private val orbPopAt = DoubleArray(3) { -100.0 }
    private var bellSwingAt = -100.0
    private var giftOpenAt = -100.0

    init {
        SymphonyRuntime.active = this
    }

    suspend fun prepareAudio() {
        try {
            withContext(Dispatchers.IO) { audio.load() }
            audioPrepared = true
            Log.i(TAG, "audio prepared")
            maybeStart()
        } catch (t: Throwable) {
            Log.e(TAG, "audio prepare failed", t)
            showMessage("音频加载失败，请重新打开应用", 0.0)
        }
    }

    internal fun attachScene(scene: StageBinding) {
        binding = scene
        resetVisuals(scene)
        maybeStart()
    }

    /** Binds the 3D band GLB so every member plays along with the audio clock. */
    internal fun attachBand(root: Entity) {
        val director = buildBandBinding(root)?.let { BandDirector(it, state.beatSeconds) }
        band = director
        director?.reset()
        Log.i(TAG, "band attached: members=${director != null}")
        maybeStart()
    }

    private fun maybeStart() {
        val scene = binding ?: return
        if (!audioPrepared || started) return
        audio.setMuted(state.muted)
        audio.start()
        state.onAudioReady()
        started = true
        resetVisuals(scene)
        ticker = scope.launch { tickLoop() }
        refreshHud(audio.positionSeconds())
        Log.i(TAG, "session started")
    }

    private suspend fun tickLoop() {
        while (scope.isActive) {
            val now = audio.positionSeconds()
            for (event in state.tick(now)) applyEvent(event)
            updateVisuals(now)
            band?.update(now, state.phase, state.appliedVoices, state.finaleElapsed, state.memberLeft)
            refreshHud(now)
            delay(16L)
        }
    }

    private fun applyEvent(event: TickEvent) {
        when (event) {
            is TickEvent.VoicesApplied -> audio.applyMix(event.voices, state.memberLeft)
            is TickEvent.PhraseStarted -> audio.triggerPhrase(event.phraseIndex)
            TickEvent.FinaleBarStarted -> Unit
            TickEvent.FinaleStarted -> audio.startFinale()
            is TickEvent.FinaleEnded -> audio.endFinale(event.restored, state.memberLeft)
        }
    }

    fun handleTap(target: Target) {
        if (!started) return
        val now = audio.positionSeconds()
        val result = state.tap(target, now)
        Log.i(TAG, "tap $target at ${"%.2f".format(now)} -> $result phase=${state.phase}")
        when (result) {
            is TapResult.VoiceToggled -> {
                audio.playPreview(result.voice)
                orbPopAt[result.voice.ordinal] = now
                audio.applyMix(state.appliedVoices, state.memberLeft)
                if (result.unlockedNow) {
                    val text = when {
                        result.allUnlocked -> "三个声部已苏醒 · 选中舞台顶端的星星，开启交响"
                        else -> "已唤醒${result.voice.colorName} · ${result.voice.title}，下一个小节加入"
                    }
                    showMessage(text, now)
                }
            }
            is TapResult.BellRung -> {
                if (result.acceptedHit) {
                    bellSwingAt = now
                    audio.playHit()
                } else {
                    showMessage("稍等片刻再敲响铜铃", now)
                }
            }
            TapResult.GiftOpened -> {
                giftOpenAt = now
                audio.playGift()
                showMessage("礼物打开了", now)
            }
            is TapResult.FinaleRequested -> {
                audio.fadeOutPhrases()
                showMessage("交响即将开始", now)
            }
            is TapResult.StarLocked -> {
                showMessage("还需解锁 ${result.remaining} 个声部，才能开启交响", now)
            }
            is TapResult.Ignored -> {
                if (result.reason.isNotBlank()) showMessage(result.reason, now)
            }
            is TapResult.MemberToggled -> Unit
        }
        refreshHud(now)
    }

    /** Tapping a band member: switches their voice, or lets the member "sneak away" and return. */
    fun handleMemberTap(member: Member) {
        if (!started) return
        val now = audio.positionSeconds()
        val result = state.tapMember(member, now)
        Log.i(TAG, "tapMember ${member.title} at ${"%.2f".format(now)} -> $result phase=${state.phase}")
        when (result) {
            is TapResult.VoiceToggled -> {
                audio.playPreview(result.voice)
                orbPopAt[result.voice.ordinal] = now
                audio.applyMix(state.appliedVoices, state.memberLeft)
                if (result.unlockedNow) {
                    val text = if (result.allUnlocked) {
                        "三个声部已苏醒 · 选中舞台顶端的星星，开启交响"
                    } else {
                        "已唤醒${result.voice.colorName} · ${result.voice.title}，下一个小节加入"
                    }
                    showMessage(text, now)
                }
            }
            is TapResult.MemberToggled -> {
                audio.applyMix(state.appliedVoices, state.memberLeft)
                if (result.left) {
                    showMessage("${member.title}溜了… 听出来了吗？", now)
                } else {
                    audio.playPreview(member.voice)
                    showMessage("${member.title}回来了", now)
                }
            }
            is TapResult.Ignored -> if (result.reason.isNotBlank()) showMessage(result.reason, now)
            else -> Unit
        }
        refreshHud(now)
    }

    fun toggleMute() {
        val muted = state.toggleMute()
        audio.setMuted(muted)
        refreshHud(audio.positionSeconds())
    }

    fun restart() {
        if (!started) return
        fullReset("体验已重置")
    }

    fun exit() {
        ticker?.cancel()
        ticker = null
        started = false
        audio.stop()
        onExit()
    }

    fun onHostPause() {
        if (!started) return
        ticker?.cancel()
        ticker = null
        started = false
        audio.stop()
        Log.i(TAG, "paused: audio stopped and schedule cleared")
    }

    fun onHostResume() {
        val scene = binding ?: return
        if (!audioPrepared || started) return
        audio.start()
        started = true
        fullReset("体验已重置")
        ticker = scope.launch { tickLoop() }
        Log.i(TAG, "resumed: experience reset to dormant")
    }

    fun dispose() {
        ticker?.cancel()
        ticker = null
        started = false
        audio.release()
        if (SymphonyRuntime.active === this) SymphonyRuntime.active = null
    }

    private fun fullReset(message: String) {
        state.reset()
        audio.resetMix()
        audio.applyMix(state.appliedVoices, state.memberLeft)
        audio.setMuted(state.muted)
        binding?.let { resetVisuals(it) }
        band?.reset()
        transientMessage = message
        messageAt = audio.positionSeconds()
        refreshHud(messageAt)
        Log.i(TAG, "full reset: phase=${state.phase} muted=${state.muted}")
    }

    private fun showMessage(text: String, now: Double) {
        transientMessage = text
        messageAt = now
    }

    private fun refreshHud(now: Double) {
        val phase = state.phase
        val statuses = Voice.entries.map { state.voiceStatus(it) }
        val message = transientMessage?.takeIf { now - messageAt < 2.4 }
        val hint = when (phase) {
            Phase.LOADING -> "正在搭建圣诞舞台…"
            Phase.DORMANT -> "点亮三颗光球，唤醒沉睡的圣诞乐队"
            Phase.CREATING -> if (state.allUnlocked) {
                "三个声部已苏醒 · 选中舞台顶端的星星，开启交响"
            } else {
                "继续点亮光球 · 点乐手可让他溜了或回来"
            }
            Phase.FINALE_PENDING -> "交响即将开始…"
            Phase.FINALE -> "倾听 · 光与声音的交响"
            Phase.FREE_PLAY -> "自由演奏 · 再次选中星星可重启交响"
        }
        val secondsLeft = if (phase == Phase.FINALE) {
            (state.finaleSeconds - state.finaleElapsed).coerceAtLeast(0.0).let { kotlin.math.ceil(it).toInt() }
        } else {
            null
        }
        val next = HudModel(
            phase = phase,
            hint = hint,
            statuses = statuses,
            muted = state.muted,
            message = message,
            finaleSecondsLeft = secondsLeft,
        )
        if (hud.value != next) hud.value = next
    }

    // region visuals

    private fun resetVisuals(scene: StageBinding) {
        orbLevel.fill(0f)
        orbApplied.fill(-1f)
        starLevel = 0.15f
        starApplied = -1f
        orbPopAt.fill(-100.0)
        bellSwingAt = -100.0
        giftOpenAt = -100.0
        for (voice in Voice.entries) {
            scene.voiceOrbs[voice]?.components?.get(TransformComponent::class.java)?.setScaleVector(Vector3(1f, 1f, 1f))
            applyOrb(scene, voice, 0f)
        }
        scene.bellSwing?.components?.get(TransformComponent::class.java)?.setEulerAngles(EulerAngles(0f, 0f, 0f))
        scene.lidPivot?.components?.get(TransformComponent::class.java)?.setEulerAngles(EulerAngles(0f, 0f, 0f))
        applyStar(scene, starLevel)
    }

    private fun applyOrb(scene: StageBinding, voice: Voice, level: Float) {
        if (kotlin.math.abs(level - orbApplied[voice.ordinal]) < 0.004f) return
        orbApplied[voice.ordinal] = level
        val mats = scene.voiceOrbMaterials[voice].orEmpty()
        if (mats.isEmpty()) return
        val c = ORB_COLORS[voice.ordinal]
        val base = Color4(c[0] * level, c[1] * level, c[2] * level, 1f)
        val emissive = Color4(c[0] * level * 1.6f, c[1] * level * 1.6f, c[2] * level * 1.6f, 1f)
        for (material in mats) {
            material.setBaseColor(base)
            material.setEmissiveColor(emissive)
        }
    }

    private fun applyStar(scene: StageBinding, level: Float) {
        if (scene.starMaterials.isEmpty()) return
        if (kotlin.math.abs(level - starApplied) < 0.004f) return
        starApplied = level
        val base = Color4(1.0f * level, 0.82f * level, 0.42f * level, 1f)
        val emissive = Color4(2.2f * level, 1.8f * level, 0.92f * level, 1f)
        for (material in scene.starMaterials) {
            material.setBaseColor(base)
            material.setEmissiveColor(emissive)
        }
    }

    private fun updateVisuals(now: Double) {
        val scene = binding ?: return
        val phase = state.phase
        val elapsed = state.finaleElapsed
        val beatPulse = if (phase == Phase.FINALE) {
            val beatPos = elapsed % state.beatSeconds
            exp(-beatPos / 0.22)
        } else {
            0.0
        }
        val freeBeatPulse = if (phase == Phase.FREE_PLAY) {
            val beatPos = now % state.beatSeconds
            exp(-beatPos / 0.25)
        } else {
            0.0
        }
        val bellPulse = exp(-(now - bellSwingAt).coerceAtLeast(0.0) / 0.28) * 0.22

        for (voice in Voice.entries) {
            val on = voice in state.appliedVoices
            val base = when (phase) {
                Phase.LOADING, Phase.DORMANT, Phase.CREATING -> if (on) 0.88f else 0.04f
                Phase.FINALE_PENDING -> 0.9f
                Phase.FINALE -> {
                    val climax = if (elapsed in 18.0..24.0) 0.25 else 0.0
                    (0.92 + 0.18 * beatPulse + climax).toFloat()
                }
                Phase.FREE_PLAY -> if (on) (0.86 + 0.10 * freeBeatPulse).toFloat() else 0.22f
            }
            val target = (base + bellPulse.toFloat()).coerceIn(0f, 1.4f)
            orbLevel[voice.ordinal] += (target - orbLevel[voice.ordinal]) * 0.12f
            applyOrb(scene, voice, orbLevel[voice.ordinal])
        }

        val starTarget = when {
            phase == Phase.FINALE -> (1.25 + 0.45 * beatPulse + if (elapsed > 27.0) 0.5 else 0.0).toFloat()
            state.allUnlocked -> (0.65 + 0.25 * sin(now * 3.0)).toFloat().coerceAtLeast(0.3f)
            else -> 0.18f
        }
        starLevel += (starTarget - starLevel) * 0.1f
        applyStar(scene, starLevel)

        for (voice in Voice.entries) {
            val entity = scene.voiceOrbs[voice] ?: continue
            val t = now - orbPopAt[voice.ordinal]
            val scale = if (t in 0.0..0.4) 1f + 0.28f * sin(PI * t / 0.4).toFloat() else 1f
            entity.components.get(TransformComponent::class.java)?.setScaleVector(Vector3(scale, scale, scale))
        }

        scene.bellSwing?.let { entity ->
            val t = now - bellSwingAt
            val degrees = if (t in 0.0..1.4) (15.0 * exp(-1.6 * t) * sin(2.0 * PI * t / 0.66)).toFloat() else 0f
            entity.components.get(TransformComponent::class.java)?.setEulerAngles(EulerAngles(degrees, 0f, 0f))
        }

        scene.lidPivot?.let { entity ->
            val degrees = if (giftOpenAt < 0.0) {
                0f
            } else {
                val p = ((now - giftOpenAt) / 1.0).coerceIn(0.0, 1.0)
                val ease = 1.0 - (1.0 - p) * (1.0 - p)
                (-95.0 * ease).toFloat()
            }
            entity.components.get(TransformComponent::class.java)?.setEulerAngles(EulerAngles(degrees, 0f, 0f))
        }

        updateSnow(scene, now)
    }

    private fun updateSnow(scene: StageBinding, now: Double) {
        val t = now.toFloat()
        for (flake in scene.snowFlakes) {
            val wrapped = ((flake.y0 - flake.speed * t) % SNOW_HEIGHT + SNOW_HEIGHT) % SNOW_HEIGHT
            val x = flake.baseX + flake.sway * sin(t * flake.swirl + flake.phase)
            val z = flake.baseZ + flake.sway * 0.6f * cos(t * flake.swirl * 0.7f + flake.phase * 1.3f)
            flake.entity.components.get(TransformComponent::class.java)?.setPosition(Vector3(x, SNOW_MIN_Y + wrapped, z))
        }
    }

    // endregion
}
