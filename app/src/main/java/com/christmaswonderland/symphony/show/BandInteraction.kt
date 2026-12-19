package com.christmaswonderland.symphony.show

import android.util.Log
import com.christmaswonderland.symphony.content.BandBinding
import com.christmaswonderland.symphony.content.findDeep
import com.christmaswonderland.symphony.content.prefix
import com.christmaswonderland.symphony.game.Member
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.BlendShapeControllerComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D
import kotlin.math.hypot

internal val BAND_NAMES = linkedMapOf(
    Member.DRUMS to "鼓手：叶世荣",
    Member.BASS to "贝斯：黄家强",
    Member.LEAD_GUITAR to "主音吉他：黄贯中",
    Member.VOCAL to "主唱：KOKIA",
)

// Floor + cushion top - seated hip height + a small contact clearance.
internal const val STOOL_SEATED_ROOT_Y = .236f + .30f - .17f + .012f

internal class BandInteraction(
    private val root: Entity,
    private val binding: BandBinding,
    private val content: SpatialViewContent,
    private val labels: Map<Member, Entity>,
    private val audio: ShowAudio,
    chairs: List<Entity>,
) {
    private val state = SeatAssignments()
    private val chairPositions = listOf(
        Vector3(-1.95f, STOOL_SEATED_ROOT_Y, -0.26f), Vector3(-1.95f, STOOL_SEATED_ROOT_Y, -1.06f),
        Vector3(1.95f, STOOL_SEATED_ROOT_Y, -0.26f), Vector3(1.95f, STOOL_SEATED_ROOT_Y, -1.06f),
    )
    private val desired = mutableMapOf<Member, Vector3>()
    // Same transform as the band, but outside PortalWorld so nearby musicians remain visible.
    private val audienceRoot = Entity().apply {
        setName("NearbyMusicians")
        components.set(TransformComponent().apply {
            val transform = root.components.get(TransformComponent::class.java)!!
            setPosition(transform.position)
            setEulerAngles(transform.eulerAngles)
            setScaleVector(transform.scaleVector)
        })
        content.addEntity(this)
    }
    private val outsidePortal = mutableSetOf<Member>()
    private val returning = mutableSetOf<Member>()
    private val sitWeight = FloatArray(Member.entries.size)
    private val morphs = BAND_NAMES.keys.associateWith { member ->
        binding.rigs[member]?.root?.findDeep("${member.prefix()}_Body")?.let { body ->
            body.components.get(BlendShapeControllerComponent::class.java)
                ?: BlendShapeControllerComponent().also { body.components.set(it) }
        }
    }
    private var available = emptySet<Member>()
    private var hovered: Member? = null
    private val hoverMembers = buildMap<Long, Member> {
        fun record(entity: Entity, member: Member) {
            put(entity.getUUID(), member)
            entity.getChildren().forEach { record(it, member) }
        }
        BAND_NAMES.keys.forEach { member ->
            binding.rigs[member]?.let { rig ->
                record(rig.root, member)
                rig.hit?.let { put(it.getUUID(), member) }
            }
        }
    }.toMutableMap()
    private val drumKit = binding.rigs[Member.DRUMS]?.root?.findDeep("Drums_Kit")

    init {
        // The kit belongs to the stage: only the drummer travels to a chair.
        binding.rigs[Member.DRUMS]?.let { rig ->
            rig.root.findDeep("Drums_Kit")?.let { kit ->
                kit.components.get(TransformComponent::class.java)?.let { transform ->
                    val p = rig.root.convertPositionTo(transform.position, root)
                    kit.setParent(root)
                    transform.setPosition(p)
                }
            }
        }
        buildChairs(chairs)
        labels.forEach { (member, label) ->
            root.addChild(label)
            hoverMembers[label.getUUID()] = member
            label.enabled = false
            if (label.components.get(TransformComponent::class.java) == null) {
                label.components.set(TransformComponent())
            }
        }
        Log.i("BandInteraction", "ready: four chairs, ${labels.size} labels")
    }

    val muted: Set<Member> get() = BAND_NAMES.keys.filterTo(mutableSetOf()) { state.muted(it) }

    fun accepts(entity: Entity): Boolean = member(entity.getUUID()) in available
    private fun member(id: Long): Member? = hoverMembers[id]

    fun hover(id: Long?) {
        hovered = id?.let { member(it) }?.takeIf { it in available }
        // Apply on the event, including hiding the previous label; no timeline-frame delay.
        updateLabels()
    }

    fun begin(entity: Entity?) {
        val member = entity?.let { member(it.getUUID()) }?.takeIf { it in available } ?: return
        if (!state.begin(member)) return
        val p = binding.rigs.getValue(member).root.components.get(TransformComponent::class.java)!!.position
        desired[member] = Vector3(p.x, p.y, p.z)
        syncAudio()
    }

    fun drag(delta: Offset3D) {
        val member = state.dragging ?: return
        val space = content.localSpatialCoordinateSpace
        val a = content.convertPosition(Vector3(delta.x, delta.y, delta.z), ViewCoordinateSpace.Local, space)
        val b = content.convertPosition(Vector3(0f, 0f, 0f), ViewCoordinateSpace.Local, space)
        val localA = root.convertPositionFrom(a, space.origin)
        val localB = root.convertPositionFrom(b, space.origin)
        val p = desired.getValue(member)
        desired[member] = Vector3(
            (p.x + localA.x - localB.x).coerceIn(-2.8f, 2.8f),
            (p.y + localA.y - localB.y).coerceIn(0.236f, 1.8f),
            (p.z + localA.z - localB.z).coerceIn(-3.0f, 2.6f),
        )
    }

    fun end(cancel: Boolean = false) {
        val member = state.dragging ?: return
        val p = desired.getValue(member)
        val chair = chairPositions.indices.filter { index -> state.seats.none { it.key != member && it.value == index } }
            .minByOrNull { distance(p, chairPositions[it]) }
            ?.takeIf { distance(p, chairPositions[it]) < 0.55f }
        if (cancel) state.cancel() else state.drop(chair)
        desired[member] = state.seats[member]?.let { chairPositions[it] }
            ?: binding.rigs.getValue(member).basePosition
        returning += member
        syncAudio()
        Log.i("BandInteraction", "drop $member chair=${state.seats[member]} muted=${state.muted(member)} cancel=$cancel")
    }

    fun reset() {
        state.reset()
        BAND_NAMES.keys.forEach { setAudienceLayer(it, false) }
        desired.clear()
        returning.clear()
        sitWeight.fill(0f)
        morphs.values.forEach { it?.setBlendShapeWeight("RestSeat", 0f) }
        hovered = null
        available = emptySet()
        labels.values.forEach { it.enabled = false }
        syncAudio()
    }

    private fun syncAudio() { BAND_NAMES.keys.forEach { audio.setMemberMuted(it, state.muted(it)) } }

    fun update(active: Set<Member>, drumKitVisible: Boolean = Member.DRUMS in active) {
        available = active
        drumKit?.enabled = drumKitVisible
        for (member in BAND_NAMES.keys) {
            val rig = binding.rigs[member] ?: continue
            rig.hit?.enabled = member in active
            val transform = rig.root.components.get(TransformComponent::class.java) ?: continue
            val targetSit = if (member in state.seats && state.dragging != member) 1f else 0f
            val prev = sitWeight[member.ordinal]
            val next = prev + (targetSit - prev) * 0.20f
            if (kotlin.math.abs(next - prev) > 0.0001f) morphs[member]?.setBlendShapeWeight("RestSeat", next)
            sitWeight[member.ordinal] = next
            if (state.muted(member) || member in returning) {
                val target = desired[member] ?: state.seats[member]?.let { chairPositions[it] } ?: rig.basePosition
                val p = transform.position
                val t = if (state.dragging == member) 1f else 0.22f
                val support = if (targetSit > 0f) STOOL_SEATED_ROOT_Y else 0.236f - 0.10f * next
                val y = (p.y + (target.y-p.y)*t).coerceAtLeast(support)
                transform.setPosition(Vector3(p.x + (target.x-p.x)*t, y, p.z + (target.z-p.z)*t))
                transform.setEulerAngles(rig.baseRoot)
                if (state.dragging != member && distance(transform.position, target) < 0.005f && kotlin.math.abs(transform.position.y-target.y) < 0.005f) {
                    transform.setPosition(target)
                    returning -= member
                }
            }
            val p = transform.position
            setAudienceLayer(member, p.z > 0.6f)
            rig.hit?.components?.get(TransformComponent::class.java)?.setPosition(Vector3(p.x, p.y+0.43f, p.z))
        }
        updateLabels()
    }

    private fun updateLabels() {
        labels.forEach { (member, label) ->
            val visible = member in available && (hovered == member || state.dragging == member)
            if (visible) binding.rigs[member]?.root?.components?.get(TransformComponent::class.java)?.position?.let { p ->
                label.components.get(TransformComponent::class.java)?.setPosition(Vector3(p.x, p.y+0.94f, p.z+0.10f))
            }
            if (label.enabled != visible) label.enabled = visible
        }
    }

    /** Prevent the beat animation from resetting a dragged, seated or returning root. */
    val controlled: Set<Member> get() = muted + returning
    private fun setAudienceLayer(member: Member, outside: Boolean) {
        if ((member in outsidePortal) == outside) return
        val parent = if (outside) audienceRoot else root
        binding.rigs[member]?.let { rig ->
            rig.root.setParent(parent)
            rig.hit?.setParent(parent)
        }
        labels[member]?.setParent(parent)
        if (outside) outsidePortal.add(member) else outsidePortal.remove(member)
    }
    private fun distance(a: Vector3, b: Vector3) = hypot(a.x-b.x, a.z-b.z)

    private fun buildChairs(chairs: List<Entity>) {
        require(chairs.size == chairPositions.size)
        chairPositions.forEachIndexed { i, p ->
            val chair = chairs[i].apply {
                setName("RestChair$i")
                components.set(TransformComponent().apply { setPosition(Vector3(p.x, 0.236f, p.z)) })
            }
            root.addChild(chair)
        }
    }
}
