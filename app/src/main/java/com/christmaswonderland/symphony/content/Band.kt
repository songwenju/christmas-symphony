package com.christmaswonderland.symphony.content

import android.util.Log
import com.christmaswonderland.symphony.game.Member
import com.christmaswonderland.symphony.game.Phase
import com.christmaswonderland.symphony.game.Voice
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.BlendShapeControllerComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

internal fun Member.prefix(): String = when (this) {
    Member.VOCAL -> "Vocal"
    Member.KEYS -> "Keys"
    Member.DRUMS -> "Drums"
    Member.BASS -> "Bass"
    Member.RHYTHM_GUITAR -> "Rhythm"
    Member.LEAD_GUITAR -> "Lead"
}

internal fun Member.nodeName(): String = when (this) {
    Member.VOCAL -> "Band_Vocal"
    Member.KEYS -> "Band_Keys"
    Member.DRUMS -> "Band_Drums"
    Member.BASS -> "Band_Bass"
    Member.RHYTHM_GUITAR -> "Band_RhythmGuitar"
    Member.LEAD_GUITAR -> "Band_LeadGuitar"
}

internal fun Member.hitName(): String = "HitMember${prefix()}"

/** Authored rest pose plus the joints the director animates. */
internal class MemberRig(
    val member: Member,
    val root: Entity,
    val head: Entity?,
    val armL: Entity?,
    val armR: Entity?,
    val hit: Entity?,
    val basePosition: Vector3,
    val baseHit: Vector3,
    val side: Float,
    val baseRoot: EulerAngles,
    val baseHead: EulerAngles,
    val baseArmL: EulerAngles,
    val baseArmR: EulerAngles,
)

internal class BandBinding(
    val rigs: Map<Member, MemberRig>,
    val ringMaterials: Map<Voice, List<PhysicallyBasedMaterial>>,
    val portal: Entity?,
    val portalRingMaterials: List<PhysicallyBasedMaterial>,
)

private const val BAND_TAG = "SymphonyBand"

private val RING_NODES = mapOf(
    Voice.RED to "Ring_Red",
    Voice.BLUE to "Ring_Blue",
    Voice.GOLD to "Ring_Gold",
)

private val RING_COLORS = mapOf(
    Voice.RED to floatArrayOf(1.0f, 0.30f, 0.30f),
    Voice.BLUE to floatArrayOf(0.30f, 0.64f, 1.0f),
    Voice.GOLD to floatArrayOf(1.0f, 0.78f, 0.34f),
)

private val PORTAL_COLOR = floatArrayOf(1.0f, 0.78f, 0.34f)

/** 新舞台传送门的发光环节点 (旧舞台只有一个 Portal_Ring)。 */
private val PORTAL_RING_NODES = listOf("PortalRingCore", "PortalRingA", "PortalRingB", "PortalRingC")

private fun Entity.transformOrNull(): TransformComponent? = components.get(TransformComponent::class.java)

private fun Entity.addMemberHit(name: String, pos: Vector3): Entity {
    val proxy = Entity().apply {
        setName(name)
        components.set(TransformComponent().apply { setPosition(pos) })
        components.set(InteractableComponent())
        components.set(
            CollisionComponent(
                collisionShape = listOf(ShapeResource.createBox(Vector3(0.62f, 0.90f, 0.48f))),
                physicsMaterial = PhysicsMaterialResource(),
            )
        )
    }
    addChild(proxy)
    return proxy
}

internal fun buildBandBinding(root: Entity, stageRoot: Entity = root): BandBinding? {
    val rigs = LinkedHashMap<Member, MemberRig>()
    for (member in Member.entries) {
        val node = root.findDeep(member.nodeName()) ?: continue
        val rootTransform = node.transformOrNull() ?: continue
        val prefix = member.prefix()
        val head = node.getChildren().firstOrNull { it.getName() == "${prefix}_Head" }
        val armL = node.getChildren().firstOrNull { it.getName() == "${prefix}_ArmL" }
        val armR = node.getChildren().firstOrNull { it.getName() == "${prefix}_ArmR" }
        val base = rootTransform.position
        val hitPos = Vector3(base.x, base.y + 0.43f, base.z)
        val hit = root.addMemberHit(member.hitName(), hitPos)
        rigs[member] = MemberRig(
            member = member,
            root = node,
            head = head,
            armL = armL,
            armR = armR,
            hit = hit,
            basePosition = base,
            baseHit = hitPos,
            side = if (base.x < 0f) -1f else 1f,
            baseRoot = rootTransform.eulerAngles,
            baseHead = head?.transformOrNull()?.eulerAngles ?: EulerAngles(),
            baseArmL = armL?.transformOrNull()?.eulerAngles ?: EulerAngles(),
            baseArmR = armR?.transformOrNull()?.eulerAngles ?: EulerAngles(),
        )
    }
    if (rigs.isEmpty()) {
        Log.w(BAND_TAG, "band binding failed: no member nodes found")
        return null
    }
    val ringMaterials = Voice.entries.associateWith { voice ->
        val ring = root.findDeep(RING_NODES[voice] ?: "")
        val out = mutableListOf<PhysicallyBasedMaterial>()
        ring?.collectPbrMaterials(out)
        out
    }
    // 传送门在舞台 GLB 里, 不在乐队 GLB 里
    val portal = stageRoot.findDeep("Band_Portal")
    val portalRingMaterials = mutableListOf<PhysicallyBasedMaterial>()
    for (name in PORTAL_RING_NODES) portal?.findDeep(name)?.collectPbrMaterials(portalRingMaterials)
    Log.i(
        BAND_TAG,
        "band bound: ${rigs.keys.map { it.title }} hits=${rigs.values.count { it.hit != null }} " +
            "joints=${rigs.values.count { it.head != null }}/head ${rigs.values.count { it.armL != null && it.armR != null }}/arms " +
            "rings=${ringMaterials.mapValues { it.value.size }} portal=${portal != null} portalMats=${portalRingMaterials.size}",
    )
    return BandBinding(rigs, ringMaterials, portal, portalRingMaterials)
}

/**
 * Beat-locked procedural animation for the six cartoon players. Every pose is a pure function of
 * the audio clock, so playback, muting, "sneaking away", finale and reset all stay in phase
 * without keyframes.
 */
internal class BandDirector(
    private val binding: BandBinding,
    private val beatSeconds: Double = 0.75,
) {
    private val members = Member.entries
    private val play = FloatArray(members.size)
    private val leave = FloatArray(members.size)
    private val hitMoved = BooleanArray(members.size)
    private val ringLevel = FloatArray(3) { 0.08f }
    private val ringApplied = FloatArray(3) { -1f }
    /** 每位乐手开始演奏的音乐时间, 用来做"新成员入场时其他人点头应答"的协调动作。 */
    private val joinedAt = DoubleArray(members.size) { -1.0 }
    private val wasActive = BooleanArray(members.size)
    private var lastNow = -1.0
    private var portalLevel = 0f
    private var portalApplied = -1f
    private var portalScaleApplied: Vector3? = null
    private val poses = binding.rigs.mapValues { (_, rig) ->
        listOfNotNull(rig.root.findDeep("${rig.member.prefix()}_Body"), rig.head, rig.armL, rig.armR)
            .associateWith { entity ->
                entity.components.get(BlendShapeControllerComponent::class.java)
                    ?: BlendShapeControllerComponent().also { entity.components.set(it) }
            }
    }

    private fun pose(rig: MemberRig, name: String, value: Float) {
        poses[rig.member]?.forEach { (entity, controller) ->
            val isBody = entity.getName().endsWith("_Body")
            val isHead = entity == rig.head
            // Keep faces at their authored rest shape; only the whole head follows the bow.
            if (isHead && name in listOf("Nod", "Sing")) {
                controller.setBlendShapeWeight(name, 0f)
                return@forEach
            }
            val supported = name == "Bow" || (isBody && name == "Breath") ||
                (isBody && rig.member != Member.DRUMS && name in listOf("StrumUp", "StrumDown", "Fret")) ||
                // The neck cut includes the top of the fretting hand; both meshes follow it.
                (isHead && rig.member != Member.DRUMS && name == "Fret") ||
                (isHead && name == "Nod") || (isHead && rig.member == Member.VOCAL && name == "Sing")
            if (supported) controller.setBlendShapeWeight(name, value)
        }
    }

    /** 0..1 的点头应答包络: 有人刚加入乐队时, 已上场的乐手在 1.4 秒内轻轻点头回应。 */
    private fun acknowledgment(now: Double, member: Member): Float {
        var best = 0f
        for (other in members) {
            if (other == member) continue
            val at = joinedAt[other.ordinal]
            if (at < 0.0) continue
            val age = now - at
            if (age in 0.0..1.4) best = maxOf(best, exp(-age * 3.2).toFloat())
        }
        return best
    }

    /** The waist morph bends body, head and hands together, keeping feet planted. */
    fun bow(amount: Float, drummerStep: Float = 1f) {
        for (rig in binding.rigs.values) {
            val p = rig.basePosition
            // Step left of the stationary kit, still on the drum riser.
            val position = if (rig.member == Member.DRUMS) {
                Vector3(p.x - .70f * drummerStep, p.y, p.z)
            } else p
            rig.root.transformOrNull()?.setPosition(position)
            rig.root.transformOrNull()?.setEulerAngles(rig.baseRoot)
            rig.armL?.transformOrNull()?.setEulerAngles(rig.baseArmL)
            rig.armR?.transformOrNull()?.setEulerAngles(rig.baseArmR)
            for (name in listOf("Breath", "StrumUp", "StrumDown", "Fret", "Nod", "Sing")) pose(rig, name, 0f)
            pose(rig, "Bow", amount)
        }
    }

    fun reset() {
        play.fill(0f)
        leave.fill(0f)
        hitMoved.fill(false)
        ringLevel.fill(0.08f)
        ringApplied.fill(-1f)
        joinedAt.fill(-1.0)
        wasActive.fill(false)
        lastNow = -1.0
        portalLevel = 0f
        portalApplied = -1f
        portalScaleApplied = null
        for (rig in binding.rigs.values) {
            for (name in listOf("Bow", "Breath", "StrumUp", "StrumDown", "Fret", "Nod", "Sing")) pose(rig, name, 0f)
            rig.root.transformOrNull()?.let {
                it.setPosition(rig.basePosition)
                it.setEulerAngles(rig.baseRoot)
            }
            rig.hit?.transformOrNull()?.setPosition(rig.baseHit)
            rig.head?.transformOrNull()?.setEulerAngles(rig.baseHead)
            rig.armL?.transformOrNull()?.setEulerAngles(rig.baseArmL)
            rig.armR?.transformOrNull()?.setEulerAngles(rig.baseArmR)
        }
        for (voice in Voice.entries) applyRing(voice, 0.08f)
        applyPortal(0f, 0f)
    }

    fun update(
        now: Double,
        phase: Phase,
        applied: Set<Voice>,
        finaleElapsed: Double,
        left: Set<Member>,
        active: Set<Member> = Member.entries.toSet(),
        drivePortal: Boolean = true,
        controlled: Set<Member> = emptySet(),
    ) {
        val beat = now / beatSeconds
        val beatPos = beat - floor(beat)
        val pulse = exp(-beatPos * 4.5)
        val step = beat * 2.0
        val stepPos = step - floor(step)
        val pressA = exp(-stepPos * 4.0)
        val pressB = exp(-((stepPos + 0.5) % 1.0) * 4.0)
        val barPhase = (beat / 4.0) % 1.0
        val sway = sin(barPhase * 2.0 * PI)
        val strum = 0.5 + 0.5 * sin(beat * 4.0 * PI)

        val intensity = when {
            phase == Phase.FINALE && finaleElapsed in 18.0..24.0 -> 1.55f
            phase == Phase.FINALE -> 1.30f
            phase == Phase.FINALE_PENDING -> 1.10f
            phase == Phase.FREE_PLAY -> 1.08f
            else -> 1.0f
        }

        // 音乐时钟在合奏段会回绕到 0, 这时重新记录在场乐手的入场点。
        if (now + 0.001 < lastNow) {
            joinedAt.fill(-1.0)
            wasActive.fill(false)
        }
        lastNow = now
        for (member in members) {
            val present = member in active
            if (present && !wasActive[member.ordinal]) joinedAt[member.ordinal] = now
            wasActive[member.ordinal] = present
        }
        // 每两小节由贝斯先"起句"、主音吉他接"答句", 前排不会像镜像一样同步摇摆。
        val tradeBar = floor(beat / 4.0).toInt() % 2 == 0
        val bassLead = if (tradeBar) 1f else 0.4f
        val leadAnswer = if (tradeBar) 0.4f else 1f

        for (member in members) {
            val rig = binding.rigs[member] ?: continue
            val index = member.ordinal
            val isLeft = member in left
            val targetPlay = if (member in active && member.voice in applied && !isLeft) 1f else 0f
            // Fast attack, slower release so players fade out instead of snapping to rest.
            play[index] += (targetPlay - play[index]) * (if (targetPlay > play[index]) 0.22f else 0.10f)
            val leaveTarget = if (isLeft) 1f else 0f
            leave[index] += (leaveTarget - leave[index]) * 0.14f
            val lv = leave[index].coerceIn(0f, 1f)
            val phrase = sin(beat * PI / 8.0 + index * 0.7).toFloat()
            val energy = play[index] * intensity * (0.88f + 0.12f * phrase)
            val memberSway = sin(barPhase * 2.0 * PI + index * 0.55).toFloat()
            val ack = acknowledgment(now, member)
            val sleep = 1f - play[index]

            var headPitch = 0f
            var headYaw = 0f
            var armLPitch = 0f
            var armLYaw = 0f
            var armRPitch = 0f
            var armRYaw = 0f
            var rootRoll = 0f
            var rootYaw = 0f
            var rootPitch = 0f
            var bob = 0f

            when (member) {
                Member.VOCAL -> {
                    rootRoll = 1.8f * memberSway
                    rootYaw = 2.0f * phrase
                    rootPitch = 1.4f * pulse.toFloat() + 1.2f * phrase + 1.0f * ack
                    headPitch = -2.2f * pulse.toFloat() + 1.6f * sin(beat * PI).toFloat()
                    // 扫弦手绕手腕上下扫, 按弦手在琴颈上小幅揉动
                    armRPitch = -3f + 14f * strum.toFloat()
                    armLYaw = 6f * sin(now * 2.4).toFloat()
                    bob = 0.012f * pulse.toFloat()
                }
                Member.KEYS -> {
                    rootRoll = 1.6f * sway.toFloat()
                    headPitch = 3.0f * pressA.toFloat()
                    armLPitch = 7.5f * pressA.toFloat()
                    armRPitch = 7.5f * pressB.toFloat()
                }
                Member.DRUMS -> {
                    headPitch = 2.6f * (pressA + pressB).toFloat()
                    // Stick tips land on the snare (left) and elevated tom (right).
                    // Keep the torso planted because the kit is a separate stage entity.
                    armLPitch = -53f + 40f * pressA.toFloat()
                    armRPitch = -70f + 36f * pressB.toFloat()
                    armRYaw = -15f
                }
                Member.BASS -> {
                    rootRoll = 1.4f * memberSway
                    rootYaw = 1.8f * phrase
                    rootPitch = 2.2f * bassLead * pulse.toFloat() + 0.8f * ack
                    headPitch = 2.8f * pressA.toFloat() + 1.2f * sin(beat * PI).toFloat()
                    armRPitch = -3f + 12f * strum.toFloat()
                    armLYaw = 5f * sin(beat * 2.0 * PI).toFloat()
                    bob = 0.010f * pressA.toFloat()
                }
                Member.RHYTHM_GUITAR -> {
                    rootRoll = 2.4f * sway.toFloat()
                    rootYaw = 2.4f * (strum - 0.5f).toFloat()
                    headPitch = 2.8f * pressA.toFloat()
                    armRPitch = 9.5f * strum.toFloat()
                    armLPitch = 2.0f * sin(beat * 2.0 * PI).toFloat()
                }
                Member.LEAD_GUITAR -> {
                    rootRoll = 2.0f * memberSway
                    rootYaw = 2.8f * phrase
                    rootPitch = 2.2f * leadAnswer * pressB.toFloat() + 0.8f * phrase + 0.8f * ack
                    headPitch = 2.6f * pressA.toFloat() + 1.2f * sin(beat * PI).toFloat()
                    armRPitch = -3f + 12f * strum.toFloat()
                    bob = 0.009f * pressA.toFloat()
                    // Lifts the neck during the build-up and the climax.
                    val lift = when {
                        phase == Phase.FINALE && finaleElapsed > 18.0 -> 7f
                        phase == Phase.FINALE_PENDING -> 5f
                        else -> 0f
                    }
                    armLPitch = -lift + 4f * sin(beat * 2.0 * PI).toFloat()
                }
            }

            // "Sneaking away": hop sideways off the stage and slip back behind the pines.
            val hop = 0.16f * sin(PI * lv).toFloat()
            val slideX = rig.side * 2.20f * lv
            val slideZ = 0.70f * lv

            if (member !in controlled) rig.root.transformOrNull()?.let {
                it.setEulerAngles(
                    EulerAngles(
                        pitch = rig.baseRoot.pitch + rootPitch * energy,
                        yaw = rig.baseRoot.yaw + rootYaw * energy,
                        roll = rig.baseRoot.roll + rootRoll * energy + rig.side * 16f * lv,
                    )
                )
                it.setPosition(
                    Vector3(
                        rig.basePosition.x + slideX,
                        rig.basePosition.y + bob * energy + hop,
                        rig.basePosition.z + slideZ,
                    )
                )
            }
            // Only touch the hit proxy while the member is moving; at rest it stays put.
            val moving = lv > 0.0005f
            if (member !in controlled && (moving || hitMoved[index])) {
                rig.hit?.transformOrNull()?.setPosition(
                    Vector3(
                        rig.baseHit.x + slideX,
                        rig.baseHit.y + hop,
                        rig.baseHit.z + slideZ,
                    )
                )
                hitMoved[index] = moving
            }
            // 头部是刚性切开的独立节点, 转动时脖子/下巴切缝会露出来(看着像嘴裂开), 所以头部保持静止
            rig.head?.transformOrNull()?.setEulerAngles(
                EulerAngles(
                    pitch = rig.baseHead.pitch,
                    yaw = rig.baseHead.yaw,
                    roll = rig.baseHead.roll,
                )
            )
            val armEnergy = if (member == Member.DRUMS) play[index] else energy
            rig.armL?.transformOrNull()?.setEulerAngles(
                EulerAngles(
                    pitch = rig.baseArmL.pitch + armLPitch * armEnergy,
                    yaw = rig.baseArmL.yaw + armLYaw * armEnergy,
                    roll = rig.baseArmL.roll,
                )
            )
            rig.armR?.transformOrNull()?.setEulerAngles(
                EulerAngles(
                    pitch = rig.baseArmR.pitch + armRPitch * armEnergy,
                    yaw = rig.baseArmR.yaw + armRYaw * armEnergy,
                    roll = rig.baseArmR.roll,
                )
            )
            val performing = if (member in controlled) 0f else play[index]
            val stroke = sin(beat * 4.0 * PI).toFloat()
            pose(rig, "StrumUp", stroke.coerceAtLeast(0f) * performing)
            pose(rig, "StrumDown", (-stroke).coerceAtLeast(0f) * performing)
            pose(rig, "Fret", (0.5f + 0.5f * sin(beat * PI / 2).toFloat()) * performing)
            pose(rig, "Breath", (0.5f + 0.5f * sin(now * 1.7).toFloat()) * performing)
            pose(rig, "Nod", ((0.22f + 0.26f * sin(beat * PI + index * .6).toFloat()) * performing +
                0.45f * ack * play[index]).coerceAtMost(1f))
            val vocalPhrase = (0.5f + 0.5f * sin(beat * PI / 4).toFloat())
            pose(rig, "Sing", (0.15f + 0.70f * strum.toFloat()) * vocalPhrase * performing)
        }

        for (voice in Voice.entries) {
            val anyPresent = members.any { it.voice == voice && it in active && it !in left }
            val active = voice in applied && anyPresent
            val target = if (active) (0.75f + 0.55f * pulse.toFloat()).coerceAtMost(1.35f) else 0.08f
            ringLevel[voice.ordinal] += (target - ringLevel[voice.ordinal]) * 0.16f
            applyRing(voice, ringLevel[voice.ordinal])
        }

        if (drivePortal) {
            // Glowfin-style portal: circular bubble -> wide arc window -> full immersion during the finale.
            val portalTarget = when (phase) {
                Phase.LOADING, Phase.DORMANT -> 0f
                Phase.CREATING, Phase.FREE_PLAY, Phase.FINALE_PENDING -> 1f
                Phase.FINALE -> 2f
            }
            portalLevel += (portalTarget - portalLevel) * 0.055f
            applyPortal(portalLevel, pulse.toFloat())
        }
    }

    private fun applyPortal(level: Float, pulse: Float) {
        val portal = binding.portal
        val lv = level.coerceIn(0f, 2f)
        val breath = 0.014f * pulse
        val sx = if (lv <= 1f) 0.80f + 0.45f * lv else 1.25f + 0.32f * (lv - 1f)
        val sy = if (lv <= 1f) 0.80f + 0.20f * lv else 1.00f + 0.18f * (lv - 1f)
        val targetScale = Vector3(sx + breath, sy + breath, 1f)
        val prevScale = portalScaleApplied
        if (portal != null && (prevScale == null ||
                kotlin.math.abs(prevScale.x - targetScale.x) > 0.002f ||
                kotlin.math.abs(prevScale.y - targetScale.y) > 0.002f)
        ) {
            portal.transformOrNull()?.setScaleVector(targetScale)
            portalScaleApplied = targetScale
        }
        val strength = 0.9f + 0.55f * lv + 0.35f * pulse
        val key = lv * 10f + pulse
        if (kotlin.math.abs(key - portalApplied) < 0.004f) return
        portalApplied = key
        val emissive = Color4(
            PORTAL_COLOR[0] * strength,
            PORTAL_COLOR[1] * strength,
            PORTAL_COLOR[2] * strength,
            1f,
        )
        for (material in binding.portalRingMaterials) material.setEmissiveColor(emissive)
    }

    private fun applyRing(voice: Voice, level: Float) {
        if (kotlin.math.abs(level - ringApplied[voice.ordinal]) < 0.004f) return
        ringApplied[voice.ordinal] = level
        val c = RING_COLORS[voice] ?: return
        val emissive = Color4(c[0] * level * 1.5f, c[1] * level * 1.5f, c[2] * level * 1.5f, 1f)
        for (material in binding.ringMaterials[voice].orEmpty()) {
            material.setEmissiveColor(emissive)
        }
    }
}
