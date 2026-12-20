package com.christmaswonderland.symphony.show

import android.content.Context
import android.util.Log
import com.pico.spatial.core.annotation.ExperimentalSpatialApi
import com.christmaswonderland.symphony.content.findDeep
import com.pico.spatial.core.ecs.BlendShapeControllerComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.PortalComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.PortalWorldComponent
import com.pico.spatial.core.ecs.portal.PortalBackgroundMode
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.PortalMaterial
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.math.Vector3
import org.json.JSONObject

/** 圆形门洞用于入场，展开完成后转为无遮挡的完整圣诞空间。 */
@OptIn(ExperimentalSpatialApi::class)
internal class GlowPortal(context: Context, private val root: Entity, private val world: Entity) {
    private val data = JSONObject(context.assets.open("glow-portal.json").bufferedReader().use { it.readText() })
    private val fps = data.getDouble("fps")
    private val duration = data.getDouble("duration")
    private val names = data.getJSONArray("names").let { a -> List(a.length()) { a.getString(it) } }
    private val weights = data.getJSONArray("weights").let { rows ->
        Array(rows.length()) { i -> rows.getJSONArray(i).let { row -> List(row.length()) { row.getDouble(it).toFloat() } } }
    }
    private val shapes: List<BlendShapeControllerComponent>
    private val frost: List<PhysicallyBasedMaterial>
    private val edges: List<Pair<PhysicallyBasedMaterial, Float>>
    private var completed = false

    init {
        root.components.get(TransformComponent::class.java)?.setPosition(Vector3(0f, 1.62f, -2.6f))
        shapes = listOf("GlowAperture", "GlowRim", "GlowHalo", "GlowFrost").map { name ->
            val node = requireNotNull(root.findDeep(name)) { "Missing Glow mesh: $name" }
            val model = requireNotNull(node.components.get(ModelComponent::class.java))
            check(model.mesh.getBlendShapeNames().toList() == names) { "Glow morph targets not loaded in source order: $name" }
            val controller = node.components.get(BlendShapeControllerComponent::class.java)
                ?: BlendShapeControllerComponent().also { node.components.set(it) }
            check(controller.setBlendShapeWeights(weights.first())) { "Cannot set Glow morph weights: $name" }
            if (name == "GlowAperture") {
                model.materials[0] = PortalMaterial()
                node.components.set(PortalComponent(
                    targetEntity = world, enable = true, doubleSide = true,
                    allowClipping = false, allowEntityCrossing = false,
                    backgroundMode = PortalBackgroundMode.PASSTHROUGH,
                ))
            }
            controller
        }
        frost = root.findDeep("GlowFrost")!!.components.get(ModelComponent::class.java)!!.materials
            .map { it as PhysicallyBasedMaterial }
        frost.forEach { it.setDepthWrite(false) }
        edges = listOf("GlowRim", "GlowHalo").flatMap { name ->
            root.findDeep(name)!!.components.get(ModelComponent::class.java)!!.materials.map {
                val material = it as PhysicallyBasedMaterial
                val opacity = material.getOpacity()
                material.setBlendingMode(BlendingMode.FADE)
                material.setDepthWrite(false)
                material to opacity
            }
        }
        Log.i("SymphonyShow", "Circular portal ready: ${weights.size} timing frames @ $fps fps")
    }

    fun update(now: Double) {
        if (completed) return
        val tail = ((now - 4.0) / (ShowTimeline.PORTAL_OPEN_END - 4.0)).coerceIn(0.0, 1.0)
        val sourceTime = now.coerceAtLeast(0.0) + (duration - ShowTimeline.PORTAL_OPEN_END) * tail * tail
        val frame = (sourceTime * fps).coerceAtMost((weights.size - 1).toDouble())
        val i = frame.toInt()
        val j = (i + 1).coerceAtMost(weights.lastIndex)
        val t = (frame - i).toFloat()
        val values = List(3) { k -> weights[i][k] + (weights[j][k] - weights[i][k]) * t }
        shapes.forEach { it.setBlendShapeWeights(values) }
        val progress = (now / ShowTimeline.PORTAL_OPEN_END).coerceIn(0.0, 1.0)
        val edgeAlpha = (1.0 - progress*progress*(3.0 - 2.0*progress)).toFloat()
        edges.forEach { (material, opacity) -> material.setOpacity(opacity * edgeAlpha) }
        val fade = (1.0 - tail*tail*(3.0 - 2.0*tail)).toFloat()
        frost.forEach { it.setOpacity(0.22f * fade) }
        if (now >= ShowTimeline.PORTAL_OPEN_END) {
            // 门洞的背景合成也会遮住门外天空；将舞台发布到主场景并关闭整个门洞。
            world.components.remove(PortalWorldComponent::class.java)
            root.enabled = false
            completed = true
            Log.i("SymphonyShow", "Portal fully open: stage and sky are no longer circularly clipped")
        }
    }

    /** 暂停后重新开场时恢复门洞，避免直接显示整片天空。 */
    fun reset() {
        if (completed) world.components.set(PortalWorldComponent())
        root.enabled = true
        completed = false
    }
}
