package com.christmaswonderland.symphony.show

import android.content.Intent
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.christmaswonderland.symphony.content.BandBinding
import com.christmaswonderland.symphony.content.SpatialHoverTarget
import com.christmaswonderland.symphony.game.Member
import com.christmaswonderland.symphony.platform.LaunchActivity
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises real ECS transforms and audio controls; controller/hand event routing still needs a wearer. */
@RunWith(AndroidJUnit4::class)
class BandInteractionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }.get(owner)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun openingGuideIgnoresPreviousVisit() {
        val context = instrumentation.targetContext
        context.getSharedPreferences("christmas_onboarding", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("interaction_guide_seen", true).commit()
        instrumentation.startActivitySync(Intent(context, LaunchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var show: ShowController? = null
        val deadline = System.currentTimeMillis() + 25000
        while (System.currentTimeMillis() < deadline) {
            main { show = ShowRuntime.active?.takeIf { field(it, "started") == true } }
            if (show != null) break
            Thread.sleep(100)
        }
        val controller = requireNotNull(show)
        main {
            (field(controller, "ticker") as kotlinx.coroutines.Job).cancel()
            val render = controller.javaClass.getDeclaredMethod("render", Double::class.javaPrimitiveType).apply { isAccessible = true }
            val guide = field(controller, "interactionGuide") as Entity
            val start = ShowTimeline.PORTAL_OPEN_END + .35
            render.invoke(controller, start + .1)
            assertTrue("A previous visit cannot suppress the opening guide", guide.enabled)
            render.invoke(controller, start + 4.99)
            assertTrue("Guide remains visible for five seconds", guide.enabled)
            render.invoke(controller, start + 5.0)
            assertFalse("Guide clears the performance after five seconds", guide.enabled)
        }
    }

    @Test fun hoverSeatMuteAndReturnOnSpatialRuntime() {
        val context = instrumentation.targetContext
        context.getSharedPreferences("christmas_onboarding", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("interaction_guide_seen", true).commit()
        instrumentation.startActivitySync(Intent(context, LaunchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("dumpMix", true))
        var controller: ShowController? = null
        val deadline = System.currentTimeMillis() + 25000
        while (System.currentTimeMillis() < deadline) {
            main { controller = ShowRuntime.active?.takeIf { field(it, "started") == true } }
            if (controller != null) break
            Thread.sleep(100)
        }
        val show = requireNotNull(controller)
        Thread.sleep(6500)
        val interaction = field(show, "interaction") as BandInteraction
        val binding = field(show, "bandBinding") as BandBinding
        val root = field(interaction, "root") as Entity
        val content = field(interaction, "content") as SpatialViewContent
        val audio = field(show, "audio") as ShowAudio
        val rig = binding.rigs.getValue(Member.DRUMS)
        main {
            val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_HOVER_MOVE, 0f, 0f, 0)
            assertNotNull("Spatial OS hover API must resolve", SpatialHoverTarget.entityId(event))
            event.recycle()
            show.hover(rig.hit!!.getUUID())
            @Suppress("UNCHECKED_CAST")
            val labels = field(interaction, "labels") as Map<Member, Entity>
            assertTrue("Hover must show in the event callback, before another timeline frame", labels.getValue(Member.DRUMS).enabled)
            show.hover(null)
            assertFalse("Hover exit must hide immediately", labels.getValue(Member.DRUMS).enabled)
            show.hover(rig.head!!.getUUID())
            assertTrue("The head must also resolve to its member", labels.getValue(Member.DRUMS).enabled)
        }
        Thread.sleep(500)
        main {
            @Suppress("UNCHECKED_CAST")
            val labels = field(interaction, "labels") as Map<Member, Entity>
            assertTrue(labels.getValue(Member.DRUMS).enabled)
            capturePanels()
            assertTrue(show.acceptsDrag(rig.hit!!))
            show.beginDrag(rig.hit)
            moveTo(show, root, content, rig.root, Vector3(-1.95f, 0.236f, -0.40f))
            show.endDrag()
        }
        Thread.sleep(2200)
        main {
            val p = rig.root.components.get(TransformComponent::class.java)!!.position
            assertEquals(-1.95f, p.x, 0.01f)
            assertEquals(STOOL_SEATED_ROOT_Y, p.y, 0.01f)
            assertTrue("Seated hips must stay above cushion", p.y + .20f >= .236f + .30f)
            assertEquals("Hips sit toward the front so shins clear the cushion", -0.26f, p.z, 0.01f)
            val muted = field(audio, "muted") as BooleanArray
            assertTrue(muted[Member.DRUMS.ordinal])
            assertFalse(muted[Member.BASS.ordinal])
            @Suppress("UNCHECKED_CAST")
            val morphs = field(interaction, "morphs") as Map<Member, com.pico.spatial.core.ecs.BlendShapeControllerComponent?>
            assertTrue("Seated mesh channel must be applied", (morphs[Member.DRUMS]?.getBlendShapeWeight("RestSeat") ?: 0f) > 0.95f)
        }
        Thread.sleep(2500)
        main {
            show.beginDrag(rig.hit)
            moveTo(show, root, content, rig.root, Vector3(0f, 0.85f, 2.4f))
        }
        Thread.sleep(1600)
        main {
            val p = rig.root.components.get(TransformComponent::class.java)!!.position
            assertEquals(2.4f, p.z, 0.02f)
            assertEquals(0.85f, p.y, 0.02f)
            assertTrue((field(audio, "muted") as BooleanArray)[Member.DRUMS.ordinal])
            assertTrue("Nearby musician must leave the portal layer", (field(interaction, "outsidePortal") as Set<*>).contains(Member.DRUMS))
        }
        main {
            show.endDrag()
        }
        Thread.sleep(1200)
        main {
            assertFalse((field(audio, "muted") as BooleanArray)[Member.DRUMS.ordinal])
            assertEquals(rig.basePosition.x, rig.root.components.get(TransformComponent::class.java)!!.position.x, 0.03f)
            assertEquals(rig.basePosition.z, rig.root.components.get(TransformComponent::class.java)!!.position.z, 0.03f)
            assertFalse("Released musician must return inside the stage portal", (field(interaction,"outsidePortal") as Set<*>).contains(Member.DRUMS))
            show.hover(null)
        }
        Thread.sleep(5500)
        val bass = binding.rigs.getValue(Member.BASS)
        main {
            show.beginDrag(bass.hit)
            moveTo(show, root, content, bass.root, Vector3(-1.95f, 0.236f, -1.20f))
            show.endDrag()
        }
        Thread.sleep(2000)
        main {
            val muted = field(audio, "muted") as BooleanArray
            assertTrue(muted[Member.BASS.ordinal])
            assertFalse(muted[Member.DRUMS.ordinal])
            val gains = field(audio, "memberGain") as FloatArray
            assertEquals(0f, gains[Member.BASS.ordinal], 0.001f)
            assertEquals(1f, gains[Member.DRUMS.ordinal], 0.001f)
            // Native hand input can start another drag between instrumentation steps.
            show.endDrag(cancel = true)
            show.beginDrag(bass.hit)
            moveTo(show, root, content, bass.root, bass.basePosition)
            show.endDrag()
        }
        Thread.sleep(1500)
        main {
            assertFalse((field(audio, "muted") as BooleanArray)[Member.BASS.ordinal])
            assertEquals(1f, (field(audio, "memberGain") as FloatArray)[Member.BASS.ordinal], 0.001f)
        }
        main {
            val body = bass.root.getChildren().first { it.getName() == "Bass_Body" }
            val morph = body.components.get(com.pico.spatial.core.ecs.BlendShapeControllerComponent::class.java)!!
            (field(show,"ticker") as kotlinx.coroutines.Job).cancel()
            val render = show.javaClass.getDeclaredMethod("render", Double::class.javaPrimitiveType).apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val lights = field(show,"entranceLights") as Map<Member, Entity>
            render.invoke(show, ShowTimeline.DRUMMER_IN - .1)
            assertEquals(0f, lights.getValue(Member.DRUMS).components.get(com.pico.spatial.core.ecs.SpotLightComponent::class.java)!!.intensity, .001f)
            render.invoke(show, ShowTimeline.DRUMMER_IN + .5)
            assertTrue("Drummer entrance spotlight must brighten", lights.getValue(Member.DRUMS).components.get(com.pico.spatial.core.ecs.SpotLightComponent::class.java)!!.intensity > 300f)
            assertEquals(0f, lights.getValue(Member.VOCAL).components.get(com.pico.spatial.core.ecs.SpotLightComponent::class.java)!!.intensity, .001f)
            render.invoke(show,ShowTimeline.ENSEMBLE_START+.10)
            assertTrue("Bass hand must move up",requireNotNull(morph.getBlendShapeWeight("StrumUp"))>.5f)
            val vocal = binding.rigs.getValue(Member.VOCAL)
            val vocalBody = vocal.root.getChildren().first { it.getName() == "Vocal_Body" }
                .components.get(com.pico.spatial.core.ecs.BlendShapeControllerComponent::class.java)!!
            val vocalHead = vocal.head!!.components.get(com.pico.spatial.core.ecs.BlendShapeControllerComponent::class.java)!!
            assertTrue("The upper fretting hand must follow the rest of the hand",
                requireNotNull(vocalBody.getBlendShapeWeight("Fret")) > 0f)
            assertEquals("The neck cut must not tear the fretting hand",
                requireNotNull(vocalBody.getBlendShapeWeight("Fret")),
                requireNotNull(vocalHead.getBlendShapeWeight("Fret")), .001f)
            render.invoke(show,ShowTimeline.ENSEMBLE_START+.30)
            assertTrue("Bass hand must move down",requireNotNull(morph.getBlendShapeWeight("StrumDown"))>.5f)
            for (member in binding.rigs.values) {
                val face = member.head?.components?.get(com.pico.spatial.core.ecs.BlendShapeControllerComponent::class.java) ?: continue
                assertEquals("Faces must not deform to the beat", 0f, face.getBlendShapeWeight("Nod") ?: 0f, .001f)
                assertEquals("No animated mouth deformation", 0f, face.getBlendShapeWeight("Sing") ?: 0f, .001f)
            }
            val kit = field(interaction, "drumKit") as Entity
            val kitPosition = kit.components.get(TransformComponent::class.java)!!.position
            fun strike(time: Double, arm: Entity, tip: Vector3, target: Vector3) {
                repeat(80) { render.invoke(show, ShowTimeline.ENSEMBLE_START + time) }
                val p = arm.convertPositionTo(tip, root)
                assertEquals("Stick must hit drum x", target.x, p.x, .025f)
                assertEquals("Stick must reach drum surface", target.y, p.y, .015f)
                assertEquals("Stick must hit drum z", target.z, p.z, .025f)
            }
            val base = rig.basePosition
            strike(.375, rig.armL!!, Vector3(-.073f, -.111f, .188f),
                Vector3(base.x - .175f, base.y + .2065f, base.z + .20f))
            strike(.1875, rig.armR!!, Vector3(.064f, -.112f, .1875f),
                Vector3(base.x + .075f, base.y + .2835f, base.z + .245f))
            render.invoke(show, ShowTimeline.FINALE_END)
            assertTrue("Drum kit must remain visible when interaction closes", kit.enabled)
            assertFalse("Curtain call disables musician dragging", show.acceptsDrag(rig.hit!!))
            assertEquals(base.x, rig.root.components.get(TransformComponent::class.java)!!.position.x, .001f)
            render.invoke(show, ShowTimeline.FINALE_END+1.2)
            assertTrue("Drum kit must remain on stage during bow", kit.enabled)
            assertEquals(kitPosition, kit.components.get(TransformComponent::class.java)!!.position)
            val beside = rig.root.components.get(TransformComponent::class.java)!!.position
            assertEquals(base.x - .70f, beside.x, .001f)
            assertEquals(base.y, beside.y, .001f)
            assertEquals(1f,requireNotNull(morph.getBlendShapeWeight("Bow")),.001f)
            val headMorph = bass.head!!.components.get(com.pico.spatial.core.ecs.BlendShapeControllerComponent::class.java)!!
            assertEquals("Head and body must bow together",1f,requireNotNull(headMorph.getBlendShapeWeight("Bow")),.001f)
            assertEquals(0f,requireNotNull(morph.getBlendShapeWeight("StrumUp")),.001f)
            val greeting = field(show,"greeting") as Entity
            val guide = field(show,"interactionGuide") as Entity
            assertFalse(greeting.enabled)
            assertFalse("Guide stays out of the main performance", guide.enabled)
            // This test rewinds after inspecting the finale; simulate a fresh first visit.
            for (name in listOf("guideDismissed", "guidePresented")) {
                show.javaClass.getDeclaredField(name).apply { isAccessible = true }.setBoolean(show, false)
            }
            render.invoke(show, ShowTimeline.PORTAL_OPEN_END)
            assertFalse("Guide waits until all opening circles have disappeared", guide.enabled)
            render.invoke(show, ShowTimeline.PORTAL_OPEN_END + .4)
            assertTrue("Guide appears after the portal has fully opened", guide.enabled)
            assertEquals("Guide is raised into the audience view", .88f,
                guide.components.get(TransformComponent::class.java)!!.position.y, .001f)
            render.invoke(show, ShowTimeline.PORTAL_OPEN_END + .35 + 4.99)
            assertTrue("First guide remains visible for five seconds", guide.enabled)
            render.invoke(show, ShowTimeline.PORTAL_OPEN_END + .35 + 5.0)
            assertFalse("Guide disappears at five seconds", guide.enabled)
            render.invoke(show, ShowTimeline.PORTAL_OPEN_END + .4)
            assertFalse("Guide cannot return on a later replay", guide.enabled)
            render.invoke(show,ShowTimeline.GREETING_START+.7)
            assertTrue("Colorful greeting follows bow",greeting.enabled)
            assertFalse("Final greeting does not repeat the guide", guide.enabled)
            assertEquals(0f,requireNotNull(morph.getBlendShapeWeight("Bow")),.001f)
            val effects = field(show,"effects") as ShowEffects
            val update = effects.javaClass.getDeclaredMethod("updateSanta",Double::class.javaPrimitiveType).apply { isAccessible = true }
            update.invoke(effects,6.5)
            @Suppress("UNCHECKED_CAST") val legs = field(effects,"deerLegs") as List<TransformComponent>
            assertEquals(4, legs.size)
            val firstAngle = legs[0].eulerAngles.roll
            assertTrue(kotlin.math.abs(firstAngle) > 1f)
            assertEquals(-firstAngle, legs[1].eulerAngles.roll, .01f)
            update.invoke(effects,6.7)
            assertTrue(kotlin.math.abs(legs[0].eulerAngles.roll-firstAngle) > 1f)
            val santa = field(effects,"santaGlb") as Entity
            assertEquals(0f,santa.components.get(TransformComponent::class.java)!!.eulerAngles.yaw,.01f)
            update.invoke(effects, 2.0)
            val high = santa.components.get(TransformComponent::class.java)!!.position.y
            update.invoke(effects, 10.9)
            val low = santa.components.get(TransformComponent::class.java)!!.position.y
            assertTrue("Santa must descend into the audience view", high - low > .70f)
            assertTrue("Sleigh stays above musicians", low >= 1.70f)
            assertEquals(.35f, santa.components.get(TransformComponent::class.java)!!.position.z, .001f)
            assertTrue("Santa shares the stage's portal world", (field(effects,"root") as Entity).getChildren().contains(santa))
            update.invoke(effects,22.0)
            assertEquals(180f,kotlin.math.abs(santa.components.get(TransformComponent::class.java)!!.eulerAngles.yaw),.01f)
            assertNotNull("Santa's sleeve must be animated",field(effects,"greetingArm"))
            val gifts = effects.javaClass.getDeclaredMethod("updateGifts",Double::class.javaPrimitiveType).apply { isAccessible = true }
            gifts.invoke(effects,6.0)
            @Suppress("UNCHECKED_CAST") val giftEntities = field(effects,"gifts") as List<Entity>
            assertTrue("Santa must give visible presents",giftEntities.any { it.enabled })
        }
        Thread.sleep(500)
        main { capturePanels() }
    }

    /** Captures the actual attachment Compose views without depending on the wearer's gaze. */
    private fun capturePanels() {
        val type = Class.forName("com.pico.spatial.core.container.AttachmentPanel")
        @Suppress("UNCHECKED_CAST")
        val cache = type.getDeclaredMethod("access\$getAttachmentCacheMap\$cp").apply { isAccessible = true }
            .invoke(null) as Map<*, Map<*, *>>
        assertTrue("Attachment cache must contain our panels", cache.isNotEmpty())
        for (panels in cache.values) for ((tag, panel) in panels) {
            if (panel == null) continue
            val view = requireNotNull(type.getDeclaredMethod("getView").apply { isAccessible = true }.invoke(panel) as? android.view.View)
            assertTrue("Panel $tag must be measured", view.width > 0 && view.height > 0)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val file = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "panel-$tag.png")
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun moveTo(show: ShowController, root: Entity, content: SpatialViewContent, member: Entity, target: Vector3) {
        val origin = content.localSpatialCoordinateSpace
        fun pixel(p: Vector3) = content.convertPosition(root.convertPositionTo(p, origin.origin), origin, ViewCoordinateSpace.Local)
        val p = pixel(member.components.get(TransformComponent::class.java)!!.position)
        val q = pixel(target)
        show.drag(Offset3D(q.x-p.x, q.y-p.y, q.z-p.z))
    }
}
