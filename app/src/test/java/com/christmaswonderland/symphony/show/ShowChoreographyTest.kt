package com.christmaswonderland.symphony.show

import org.junit.Assert.*
import org.junit.Test

class ShowChoreographyTest {
    @Test fun skyFadesAfterPortalAndBrightensOnlyDuringClimax() {
        val start = ShowTimeline.PORTAL_OPEN_END
        assertEquals(0f, ShowChoreography.sky(0.0).opacity, 0f)
        assertEquals(0f, ShowChoreography.sky(start).opacity, 0f)
        assertEquals(.5f, ShowChoreography.sky(start + .75).opacity, .001f)
        assertEquals(1f, ShowChoreography.sky(start + 1.5).opacity, .001f)
        var previous = ShowChoreography.sky(0.0)
        for (i in 1..5500) {
            val cue = ShowChoreography.sky(i / 100.0)
            assertTrue(cue.opacity >= previous.opacity && cue.opacity in 0f..1f)
            assertTrue(kotlin.math.abs(cue.opacity - previous.opacity) < .011f)
            assertTrue(kotlin.math.abs(cue.brightness - previous.brightness) < .01f)
            previous = cue
        }
        assertEquals(.75f, ShowChoreography.sky(30.0).brightness, 0f)
        assertTrue(ShowChoreography.sky(38.0).brightness > .92f)
        assertEquals(.75f, ShowChoreography.sky(43.0).brightness, 0f)
        assertEquals(0f, ShowChoreography.sky(0.0).opacity, 0f)
    }

    @Test fun festiveLightsFollowMusicRestartAndSettleAfterSong() {
        assertEquals(.22f, ShowChoreography.festiveLight(3.9), 0f)
        assertEquals(0.0, ShowChoreography.musicTime(4.0), 0.0)
        assertEquals(0.0, ShowChoreography.musicTime(16.0), 0.0)
        assertTrue(ShowChoreography.festiveLight(4.0) > ShowChoreography.festiveLight(4.375))
        assertTrue(ShowChoreography.festiveLight(16.0) > ShowChoreography.festiveLight(16.375))
        assertTrue("Tree bulbs must visibly dim between beats",
            ShowChoreography.festiveLight(16.0) > 3 * ShowChoreography.festiveLight(16.6))
        assertEquals(ShowChoreography.festiveLight(16.0), ShowChoreography.festiveLight(16.75), .001f)
        assertTrue(ShowChoreography.festiveLight(37.0) > ShowChoreography.festiveLight(25.0))
        for (i in 460..550) assertEquals(.85f, ShowChoreography.festiveLight(i / 10.0), 0f)
    }

    @Test fun blindBoxesShuffleAllFiguresIndependentlyOfPackaging() {
        val first = blindBoxFigureOrder(kotlin.random.Random(1))
        val second = blindBoxFigureOrder(kotlin.random.Random(2))
        assertEquals((0..7).toList(), first.sorted())
        assertEquals((0..7).toList(), second.sorted())
        assertNotEquals(first, second)
        assertEquals(listOf(2,2,2,2), first.groupingBy { it % 4 }.eachCount().toSortedMap().values.toList())
    }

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
        for (time in listOf(8.0, 20.0, 38.0, 49.0)) {
            val light = ShowChoreography.lighting(time)
            assertTrue("Key light must preserve skin color", light.keyTint[2] >= .95f)
            assertTrue("Climax must not tint faces red", light.warmTint[1] >= .90f && light.warmTint[2] >= .85f)
        }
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
        assertTrue(first.y in 1.70f..2.45f)
        assertEquals(.35f, first.z, .001f)
        assertTrue(requireNotNull(ShowChoreography.santa(7.0)).x > first.x)
        assertTrue(requireNotNull(ShowChoreography.santa(22.5)).x < second.x)
        assertNull(ShowChoreography.santa(0.0))
        assertNull(ShowChoreography.santa(30.0))
    }

    @Test fun santaDescendsOnBothPassesInFrontOfStage() {
        for (start in listOf(ShowTimeline.SANTA_CROSSING_1_START, ShowTimeline.SANTA_CROSSING_2_START)) {
            var previous = requireNotNull(ShowChoreography.santa(start))
            assertEquals(2.45f, previous.y, .001f)
            for (i in 1..899) {
                val cue = requireNotNull(ShowChoreography.santa(start + i / 100.0))
                assertTrue(cue.y <= previous.y)
                assertTrue(cue.y >= 1.70f)
                assertTrue(cue.z > 0f)
                assertTrue(kotlin.math.abs(cue.y - previous.y) < .002f)
                previous = cue
            }
            assertEquals(1.70f, previous.y, .001f)
        }
    }

    @Test fun everyGiftTravelsTowardAudienceAndStaysFullSizeAfterLanding() {
        ShowChoreography.giftLaunches.forEachIndexed { i, launch ->
            assertNull(ShowChoreography.gift(i, launch-.01))
            val start = requireNotNull(ShowChoreography.gift(i,launch))
            val end = requireNotNull(ShowChoreography.gift(i,launch+ShowChoreography.GIFT_FLIGHT_DURATION))
            assertTrue(end.z > start.z+.3f)
            assertTrue(start.z >= 1.15f)
            assertTrue(kotlin.math.abs(end.x) <= .81f)
            if (i == 0) assertEquals("第一个盒子落在正中", 0f, end.x, .001f)
            assertTrue("第一批在前，第二批在后", if (i < 4) end.z in 2.18f..2.28f else end.z in 1.75f..1.83f)
            assertTrue(end.y < start.y)
            assertEquals("盲盒底部贴住地面", 0f, end.y - .147f * BLIND_BOX_SCALE, .001f)
            assertTrue("整个盲盒位于台阶外", kotlin.math.hypot(end.x, end.z + 1.85f) - .16f > 3.42f)
            assertEquals(1f, end.scale, 0f)
            assertEquals(end, ShowChoreography.gift(i,launch+20.0))
        }
        val landings = ShowChoreography.giftLaunches.mapIndexed { i, t -> requireNotNull(ShowChoreography.gift(i,t+20.0)) }
        for (i in 0..3) {
            assertTrue("第二批与第一批拉开距离", landings[i+4].z < landings[i].z - .42f)
            assertEquals("前后两批横向错开", -.20f, landings[i+4].x - landings[i].x, .001f)
        }
        for (i in landings.indices) for (j in 0 until i) {
            val a = landings[i]; val b = landings[j]
            assertTrue("每个礼盒周围留出独立操作空间", kotlin.math.hypot(a.x-b.x,a.z-b.z) >= .38f)
        }
    }

    @Test fun droppedGiftsRestOnTheirActualSupportSurface() {
        assertEquals(.235f, ShowChoreography.giftFloorY(0f,.68f), .001f)
        assertEquals(.14f, ShowChoreography.giftFloorY(0f,1.4f), .001f)
        assertEquals(.07f, ShowChoreography.giftFloorY(0f,1.65f), .001f)
        assertEquals(0f, ShowChoreography.giftFloorY(0f,3.1f), .001f)
    }
}
