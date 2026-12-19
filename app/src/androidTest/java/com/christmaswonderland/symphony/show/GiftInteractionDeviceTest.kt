package com.christmaswonderland.symphony.show

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.christmaswonderland.symphony.platform.LaunchActivity
import com.christmaswonderland.symphony.content.findDeep
import com.christmaswonderland.symphony.content.BandBinding
import com.christmaswonderland.symphony.game.Member
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GiftInteractionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }.get(owner)

    @Test fun boxHintStaysNearAndNeverReturnsAfterOpening() {
        val context = instrumentation.targetContext
        instrumentation.startActivitySync(Intent(context, LaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var show: ShowController? = null
        val deadline = System.currentTimeMillis() + 25000
        while (System.currentTimeMillis() < deadline) {
            instrumentation.runOnMainSync { show = ShowRuntime.active?.takeIf { field(it, "started") == true } }
            if (show != null) break
            Thread.sleep(100)
        }
        val controller = requireNotNull(show)
        val effects = field(controller, "effects") as ShowEffects
        @Suppress("UNCHECKED_CAST") val gifts = field(effects, "gifts") as List<Entity>
        val gift = gifts.first()
        val hint = field(effects, "giftHint") as Entity
        instrumentation.runOnMainSync {
            (field(controller, "ticker") as kotlinx.coroutines.Job).cancel()
            controller.javaClass.getDeclaredMethod("render", Double::class.javaPrimitiveType).apply {
                isAccessible = true
            }.invoke(controller, 25.0)
            controller.hover(null)
            assertTrue("First falling gift shows its hint without hovering", hint.enabled)
            gift.components.get(TransformComponent::class.java)!!.setPosition(Vector3(0f, 1.3f, 2.35f))
            controller.hover(gift.getUUID())
            assertTrue(hint.enabled)
            val p = gift.components.get(TransformComponent::class.java)!!.position
            val h = hint.components.get(TransformComponent::class.java)!!.position
            assertEquals("Hint sits just above the box", .30f, h.y-p.y, .001f)
            val body = requireNotNull(gift.findDeep("GiftBox0"))
            for (name in listOf("CartonSide0_1", "BlindBoxPrint0_1")) {
                val material = requireNotNull(body.findDeep(name)).components.get(ModelComponent::class.java)!!.materials.first() as PhysicallyBasedMaterial
                val emission = material.getEmissiveColor()
                assertTrue("Packaging keeps its brightness outside stage lights", maxOf(emission.red,emission.green,emission.blue) >= .5f)
            }
            android.util.Log.i("GiftTest", "nearby bright box hint ready")
        }
        Thread.sleep(4000)
        instrumentation.runOnMainSync {
            controller.openGift(gift)
            assertFalse("Opening hides the hint immediately", hint.enabled)
            controller.hover(requireNotNull(gift.findDeep("BlindBoxPrint0_1")).getUUID())
            assertFalse("Hovering the opened artwork cannot restore the hint", hint.enabled)
            controller.hover(gifts[1].getUUID())
            assertFalse("After the first opening, other closed boxes also stop showing instructions", hint.enabled)
            controller.beginDrag(gift)
            controller.endDrag()
            assertFalse("Dragging an opened box cannot restore the hint", hint.enabled)
            effects.update(25.5,0f,-1.0,9.5,0f)
            assertFalse("Later animation frames cannot restore the hint", hint.enabled)
            android.util.Log.i("GiftTest", "bright opened box no hint ready")
        }
        Thread.sleep(4000)
    }

    @Test fun openingTitleAndSantaCrossingsRender() {
        val context = instrumentation.targetContext
        instrumentation.startActivitySync(Intent(context, LaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var show: ShowController? = null
        val deadline = System.currentTimeMillis() + 25000
        while (System.currentTimeMillis() < deadline) {
            instrumentation.runOnMainSync { show = ShowRuntime.active?.takeIf { field(it, "started") == true } }
            if (show != null) break
            Thread.sleep(100)
        }
        val controller = requireNotNull(show)
        val render = controller.javaClass.getDeclaredMethod("render", Double::class.javaPrimitiveType).apply { isAccessible = true }
        instrumentation.runOnMainSync {
            (field(controller, "ticker") as kotlinx.coroutines.Job).cancel()
            val opening = requireNotNull(field(controller, "opening") as Entity?)
            render.invoke(controller, 0.0)
            assertFalse("Title and icon disappear on the first portal scaling frame", opening.enabled)
            assertFalse("The 3D emblem disappears on the first scaling frame", (field(controller, "openingEmblem") as Entity).enabled)
            assertNull("Loading music stops before portal scaling", field(controller, "openingMusic"))
            val band = field(controller, "bandBinding") as BandBinding
            for (time in listOf(0.0, ShowTimeline.DRUMMER_IN - .01, ShowTimeline.DRUMMER_IN + .6)) {
                render.invoke(controller, time)
                for (member in listOf(Member.DRUMS, Member.BASS, Member.LEAD_GUITAR, Member.VOCAL)) {
                    val scale = band.rigs[member]!!.root.components.get(TransformComponent::class.java)!!.scaleVector.x
                    if (member == Member.DRUMS && time > ShowTimeline.DRUMMER_IN) {
                        assertEquals("Only the drummer appears at the first entrance", 1f, scale, .001f)
                    } else {
                        assertTrue("Musicians remain hidden until their own cue: $member at $time", scale < .01f)
                    }
                }
            }
            render.invoke(controller, 0.0)
            val root = field(field(controller, "effects")!!, "root") as Entity
            for (name in listOf("BigTreeL", "BigTreeR")) {
                val tree = requireNotNull(root.findDeep(name))
                assertFalse("Old sparse needles must not render", tree.components.get(ModelComponent::class.java)!!.isVisible)
                val generated = requireNotNull(tree.findDeep("Tripo$name"))
                for (suffix in listOf("", "Red", "Green", "Cyan", "Violet")) {
                    assertNotNull("Rhythm lights share the generated tree hierarchy", generated.findDeep("${name}_TreeLamp$suffix"))
                    assertFalse("Legacy floating lamps stay hidden", requireNotNull(tree.findDeep("Legacy${name}_TreeLamp$suffix")).enabled)
                }
            }
        }
        Thread.sleep(500)
        for (elapsed in listOf(6.5, 22.0)) {
            instrumentation.runOnMainSync {
                render.invoke(controller, ShowTimeline.ENSEMBLE_START + elapsed)
                val opening = field(controller, "opening") as Entity
                assertFalse("The title clears the stage after the drum entrance", opening.enabled)
                val root = field(field(controller, "effects")!!, "root") as Entity
                val santa = requireNotNull(root.findDeep("SantaSleigh"))
                assertTrue("Santa belongs to the stage's portal world", root.getChildren().contains(santa))
                assertTrue("Santa's head must render on both crossings",
                    requireNotNull(santa.findDeep("SantaHead")).components.get(ModelComponent::class.java)!!.isVisible)
            }
            Thread.sleep(500)
        }
    }

    @Test fun foregroundGiftsCanBeCaughtAndOpened() {
        val context = instrumentation.targetContext
        instrumentation.startActivitySync(Intent(context, LaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var show: ShowController? = null
        val deadline = System.currentTimeMillis() + 25000
        while (System.currentTimeMillis() < deadline) {
            instrumentation.runOnMainSync { show = ShowRuntime.active?.takeIf { field(it,"started") == true } }
            if (show != null) break
            Thread.sleep(100)
        }
        val controller = requireNotNull(show)
        instrumentation.runOnMainSync {
            (field(controller,"ticker") as kotlinx.coroutines.Job).cancel()
            val effects = field(controller,"effects") as ShowEffects
            val root = field(effects,"root") as Entity
            val stage = requireNotNull(field(controller, "stage"))
            assertEquals("Both tree lights/stars, gold garland and wall lamps bind", 39,
                (field(stage, "festiveGoldMaterials") as List<*>).size)
            assertEquals("Red garland lamps bind separately", 8,
                (field(stage, "festiveRedMaterials") as List<*>).size)
            assertEquals("Both trees bind four distinct colored lamp materials", 8,
                (field(stage, "treeColorMaterials") as List<*>).size)
            val audience = field(effects,"audienceRoot") as Entity
            val content = field(effects,"content") as SpatialViewContent
            @Suppress("UNCHECKED_CAST") val gifts = field(effects,"gifts") as List<Entity>
            assertEquals("Every launch randomly distributes the full figure collection",
                (0..7).toList(), (field(effects,"figureOrder") as List<*>).filterIsInstance<Int>().sorted())
            val gift = gifts.first()
            val transform = gift.components.get(TransformComponent::class.java)!!
            val render = controller.javaClass.getDeclaredMethod("render",Double::class.javaPrimitiveType).apply { isAccessible = true }
            fun frame(elapsed: Double) { render.invoke(controller,ShowTimeline.ENSEMBLE_START+elapsed) }
            for (tree in listOf("BigTreeL", "BigTreeR")) for (suffix in listOf("", "Red", "Green", "Cyan", "Violet")) {
                val name = "${tree}_TreeLamp$suffix"
                val lamps = requireNotNull(root.findDeep(name)).components.get(ModelComponent::class.java)!!
                assertTrue("The tree's light string must render", lamps.isVisible)
                val material = lamps.materials.first() as PhysicallyBasedMaterial
                frame(0.0)
                val onColor = material.getEmissiveColor()
                val onBeat = maxOf(onColor.red, onColor.green, onColor.blue)
                frame(.6)
                val offColor = material.getEmissiveColor()
                val betweenBeats = maxOf(offColor.red, offColor.green, offColor.blue)
                assertTrue("Tree lamps must dim between real music beats: $onBeat -> $betweenBeats", onBeat > 3 * betweenBeats)
                when (suffix) {
                    "Red" -> assertTrue(onColor.red > onColor.green && onColor.red > onColor.blue)
                    "Green" -> assertTrue(onColor.green > onColor.red && onColor.green > onColor.blue)
                    "Cyan" -> assertTrue(onColor.blue > onColor.red && onColor.green > onColor.red)
                    "Violet" -> assertTrue(onColor.blue > onColor.green && onColor.red > onColor.green)
                }
            }
            fun move(target: Vector3) {
                val space = content.localSpatialCoordinateSpace
                fun pixel(p: Vector3) = content.convertPosition(root.convertPositionTo(p,space.origin),space,ViewCoordinateSpace.Local)
                val p = pixel(transform.position)
                val q = pixel(target)
                controller.drag(Offset3D(q.x-p.x,q.y-p.y,q.z-p.z))
            }
            frame(6.0)
            assertTrue(gift.enabled)
            assertTrue("Foreground Santa launches gifts into the audience layer", audience.getChildren().contains(gift))
            assertEquals("Only Santa's eight flying presents are interactive", 8, gifts.size)
            repeat(8) { index ->
                assertNotNull("Every blind box contains a real 3D band figure", gifts[index]
                    .findDeep("CollectibleFigure$index"))
            }
            repeat(6) { index ->
                val original = requireNotNull(root.findDeep("Gift$index"))
                assertTrue("Stage-side decorations remain enabled", original.enabled)
                val decoration = requireNotNull(original.components.get(ModelComponent::class.java))
                assertTrue("Batched traditional gifts must actually render", decoration.isVisible)
                assertTrue("Traditional gifts batch their small surfaces", decoration.materials.size <= 9)
                val p = original.components.get(TransformComponent::class.java)!!.position
                assertTrue("Decorations gather closer to the center on the floor", kotlin.math.abs(p.x) in 2.0f..2.5f && p.z > .6f && p.y < .2f)
                assertNull("Stage decoration must not be interactive", original.components.get(InteractableComponent::class.java))
                assertFalse(controller.acceptsGiftTap(original))
                assertNull("Stage-side decorations use traditional gifts", original.findDeep("BlindBox${index+8}"))
                assertNotNull("Traditional gifts retain their ribbon bows", original.findDeep("GiftKnot$index"))
            }
            assertNotNull(gift.components.get(CollisionComponent::class.java))
            frame(8.5)
            assertTrue("The approaching gift must leave the portal layer", audience.getChildren().contains(gift))
            assertEquals(1f, transform.scaleVector.x, .001f)
            assertTrue(controller.acceptsDrag(gift))
            controller.hover(gift.getUUID())
            assertTrue((field(effects,"giftHint") as Entity).enabled)
            controller.beginDrag(gift)
            assertTrue(effects.isDraggingGift)
            move(Vector3(0f,1.0f,2.6f))
            controller.endDrag()
            frame(15.0)
            assertEquals(2.6f,transform.position.z,.02f)
            assertEquals(1.0f,transform.position.y,.02f)
            assertTrue("A caught present must not disappear when its flight ends",gift.enabled)
            controller.beginDrag(gift)
            move(Vector3(1f,1.5f,2.1f))
            controller.endDrag(cancel=true)
            frame(16.0)
            assertEquals(2.6f,transform.position.z,.02f)
            assertTrue(controller.acceptsGiftTap(gift))
            controller.openGift(gift)
            assertFalse("Opening immediately clears the hint away from the lid", (field(effects,"giftHint") as Entity).enabled)
            repeat(35) { frame(16.0+it*.016) }
            @Suppress("UNCHECKED_CAST") val lids = field(effects,"giftLids") as List<Entity>
            @Suppress("UNCHECKED_CAST") val surprises = field(effects,"giftSurprises") as List<Entity>
            val frontEdge = lids.first().convertPositionTo(Vector3(0f,0f,.19f), gift)
            assertTrue("Open lid front must rise above box: $frontEdge", frontEdge.y > .25f)
            assertTrue("Lid must fold back behind its hinge: $frontEdge", frontEdge.z < -.11f)
            assertEquals("The hinged lid stays attached to its box", .145f, lids.first().components.get(TransformComponent::class.java)!!.position.y, .001f)
            val box = gift.getChildren().first { it.getName() == "GiftBox0" }
            assertTrue("Gift exterior uses lit materials", box.getChildren().first().components.get(ModelComponent::class.java)!!.materials.first() is PhysicallyBasedMaterial)
            assertTrue("Hollow box retains bottom, walls, dark inner surfaces and a bright rim", box.getChildren().size >= 18)
            gifts.forEachIndexed { index, present ->
                assertNotNull("Every flying gift has printed blind-box artwork", present.findDeep("BlindBoxPrint${index}_1"))
            }
            assertTrue("Opening reveals the 3D collectible figure",surprises.first().enabled)
            surprises.forEach { scene ->
                val children = scene.getChildren()
                assertTrue("Every figure has a snow base", children.any {
                    it.components.get(TransformComponent::class.java)!!.position.y == -.012f
                })
                assertTrue("Scene has lights at its base", children.any {
                    val p = it.components.get(TransformComponent::class.java)!!.position
                    p.y == -.005f && kotlin.math.abs(p.x) > .05f
                })
                assertTrue("Golden music notes float above the miniature", children.any {
                    it.components.get(TransformComponent::class.java)!!.position.y == .147f
                })
            }
            assertTrue(gifts.take(4).all { it.enabled })
            controller.openGift(gift)
            frame(17.0)
            assertEquals(1f,(field(effects,"giftOpenProgress") as FloatArray)[0],.001f)
            frame(25.0)
            assertTrue(gifts.all { it.enabled })
            gifts.forEach { controller.openGift(it) }
            frame(26.0)
            assertTrue("All eight random boxes can reveal their figures", surprises.all { it.enabled })
            repeat(8) { index ->
                val figure = requireNotNull(gifts[index].findDeep("CollectibleFigure$index"))
                assertTrue("Random figure must have visible geometry", figure.getChildren().any {
                    it.components.get(ModelComponent::class.java)?.isVisible == true
                })
            }
            controller.hover(null)
            android.util.Log.i("GiftTest", "opened gift scene ready")
        }
        // Leave a stable opened scene long enough for an external spatial screenshot.
        Thread.sleep(12000)
        instrumentation.runOnMainSync {
            val effects = field(controller,"effects") as ShowEffects
            effects.reset()
            @Suppress("UNCHECKED_CAST") val gifts = field(effects,"gifts") as List<Entity>
            assertTrue(gifts.none { it.enabled })
            assertFalse(effects.isDraggingGift)
            assertTrue((field(effects,"openedGifts") as BooleanArray).none { it })
        }
    }
}
