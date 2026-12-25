package com.samsaeed.catbot.bot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SelfLearningRegistryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun clustersSameItemAndSeparatesDifferentOnes() {
        val r = SelfLearningRegistry()
        val a = r.classify(TestScreens.features(0))
        assertEquals(a, r.classify(TestScreens.features(0)))
        assertEquals(a, r.classify(TestScreens.features(0, glow = 12)))
        assertNotEquals(a, r.classify(TestScreens.features(1)))
        assertNotEquals(a, r.classify(TestScreens.features(2)))
        assertEquals(3, r.size)
        assertEquals(3, r.get(a!!)!!.observations)
    }

    @Test fun threeFailuresInARowBlacklist() {
        val r = SelfLearningRegistry()
        val id = r.classify(TestScreens.features(0))!!
        assertFalse(r.recordMerge(id, MergeOutcome.FAILED))
        assertFalse(r.recordMerge(id, MergeOutcome.FAILED))
        assertTrue(r.canMerge(id))
        assertTrue(r.recordMerge(id, MergeOutcome.FAILED))
        assertFalse(r.canMerge(id))
    }

    @Test fun successResetsTheStreak() {
        val r = SelfLearningRegistry()
        val id = r.classify(TestScreens.features(0))!!
        repeat(2) { r.recordMerge(id, MergeOutcome.FAILED) }
        r.recordMerge(id, MergeOutcome.SUCCESS)
        repeat(2) { r.recordMerge(id, MergeOutcome.FAILED) }
        assertTrue(r.canMerge(id))
    }

    @Test fun ambiguityInterruptsAConsecutiveFailureStreak() {
        val r = SelfLearningRegistry()
        val id = r.classify(TestScreens.features(0))!!
        repeat(2) { r.recordMerge(id, MergeOutcome.FAILED) }
        r.recordMerge(id, MergeOutcome.AMBIGUOUS)
        repeat(2) { r.recordMerge(id, MergeOutcome.FAILED) }
        assertTrue(r.canMerge(id))
    }

    @Test fun knowledgeSurvivesRestartAndReset() {
        val file = File(tmp.root, "memory.json")
        val first = SelfLearningRegistry(file)
        val id = first.classify(TestScreens.features(1))!!
        repeat(3) { first.recordMerge(id, MergeOutcome.FAILED) }
        first.save()

        val second = SelfLearningRegistry(file)
        assertEquals(id, second.classify(TestScreens.features(1)))
        assertTrue(second.canMerge(id))
        second.reset()
        assertEquals(0, SelfLearningRegistry(file).size)
    }

    @Test fun corruptFileIsKeptAsideNotCrashing() {
        val file = File(tmp.root, "memory.json").apply { writeText("{not json") }
        assertEquals(0, SelfLearningRegistry(file).size)
        assertTrue(File(file.path + ".corrupt").exists())
    }

    @Test fun fullRegistryRefusesNewItems() {
        val r = SelfLearningRegistry(maxItems = 1)
        r.classify(TestScreens.features(0))
        assertNull(r.classify(TestScreens.features(1)))
    }

    @Test fun solverSkipsBlacklistedAndPicksNearestPair() {
        val r = SelfLearningRegistry()
        val a = r.classify(TestScreens.features(0))!!
        val b = r.classify(TestScreens.features(1))!!
        val mapper = GridMapper(Calibration(rows = 2, cols = 3))
        val cells = listOf(a, b, a, a, b, null)
        assertEquals(MergePair(0, 3, a), MergeSolver.best(cells, mapper, r))
        repeat(3) { r.recordMerge(a, MergeOutcome.FAILED) }
        assertEquals(b, MergeSolver.best(cells, mapper, r)!!.itemId)
    }
}
