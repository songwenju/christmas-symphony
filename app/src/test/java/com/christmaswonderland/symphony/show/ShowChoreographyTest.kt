package com.christmaswonderland.symphony.show

import org.junit.Assert.*
import org.junit.Test

class ShowChoreographyTest {
    @Test fun lightingBuildsAndSettlesWithoutAbruptChanges() {
        assertTrue(ShowChoreography.lighting(0.0).key < ShowChoreography.lighting(8.0).key)
        assertTrue(ShowChoreography.lighting(38.0).rim > ShowChoreography.lighting(20.0).rim)
        assertTrue(ShowChoreography.lighting(49.0).rim < ShowChoreography.lighting(45.0).rim)
        var previous = ShowChoreography.lighting(0.0)
        for (i in 1..5500) {
            val cue = ShowChoreography.lighting(i / 100.0)
            assertTrue(cue.key in 900f..1700f && cue.rim in 250f..950f && cue.warm in 600f..1600f)
            assertTrue(kotlin.math.abs(cue.key - previous.key) < 6f)
            assertTrue(kotlin.math.abs(cue.rim - previous.rim) < 6f)
            previous = cue
        }
    }

    @Test fun climaxAlignsGiftVolleyPortalAndLightTint() {
        assertEquals(0f, ShowChoreography.climax(33.0), 0f)
        assertEquals(0f, ShowChoreography.climax(43.0), 0f)
        assertEquals(1f, ShowChoreography.climax(38.0), 0f)
        assertTrue(ShowChoreography.lighting(38.0).rim > ShowChoreography.lighting(30.0).rim)
        assertTrue(ShowChoreography.lighting(38.0).rimTint[0] > ShowChoreography.lighting(30.0).rimTint[0])
        // 第二批礼物在副歌高潮段起飞, 和门洞外扩、灯扫、雪势增强同一拍。
        assertTrue(ShowChoreography.giftLaunches.drop(4).all { it in 18.0..24.0 })
        var last = ShowChoreography.lighting(0.0)
        for (i in 1..5500) {
            val cue = ShowChoreography.lighting(i / 100.0)
            for (k in 0..2) {
                assertTrue(kotlin.math.abs(cue.keyTint[k] - last.keyTint[k]) < 0.02f)
                assertTrue(kotlin.math.abs(cue.rimTint[k] - last.rimTint[k]) < 0.02f)
                assertTrue(kotlin.math.abs(cue.warmTint[k] - last.warmTint[k]) < 0.02f)
            }
            last = cue
        }
    }

    @Test fun bowFinishesBeforeGreetingAndLeavesTimeToRead() {
        assertEquals(0f, ShowChoreography.bow(-.1), 0f)
        assertEquals(0f, ShowChoreography.bow(0.0), 0f)
        assertEquals(1f, ShowChoreography.bow(1.2), 0f)
        assertEquals(0f, ShowChoreography.bow(2.75), 0f)
        assertEquals(0f, ShowChoreography.greetingScale(-.1), 0f)
        assertEquals(1f, ShowChoreography.greetingScale(.65), 0f)
        assertTrue(ShowTimeline.SHOW_END - ShowTimeline.GREETING_START >= 6)
        for (i in 0..275) assertTrue(ShowChoreography.bow(i/100.0) in 0f..1f)
    }

    @Test fun santaFacesAudienceInBothDirectionsAndClearsTrees() {
        val first = requireNotNull(ShowChoreography.santa(6.5))
        val second = requireNotNull(ShowChoreography.santa(22.0))
        assertEquals(-90f, first.yaw+first.bodyYaw, 0f)
        assertEquals(-90f, second.yaw+second.bodyYaw, 0f)
        assertEquals(0f, first.yaw, 0f)
        assertEquals(180f, second.yaw, 0f)
        assertTrue(first.y > 3.95f)
        assertTrue(requireNotNull(ShowChoreography.santa(7.0)).x > first.x)
        assertTrue(requireNotNull(ShowChoreography.santa(22.5)).x < second.x)
        assertNull(ShowChoreography.santa(0.0))
        assertNull(ShowChoreography.santa(30.0))
    }

    @Test fun everyGiftTravelsTowardAudienceAndExpires() {
        ShowChoreography.giftLaunches.forEachIndexed { i, launch ->
            assertNull(ShowChoreography.gift(i, launch-.01))
            val start = requireNotNull(ShowChoreography.gift(i,launch))
            val end = requireNotNull(ShowChoreography.gift(i,launch+2.4))
            assertTrue(end.z > start.z+4)
            assertTrue("Presents must still reach the audience from the distant sky lane", end.z > 1.3f)
            assertTrue(end.y < start.y)
            assertTrue(end.y > .8)
            assertTrue(end.scale in 0f..1f)
            assertNull(ShowChoreography.gift(i,launch+2.5))
        }
    }
}
