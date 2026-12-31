package com.musely.app.ui

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueLogicTest {

    @Test
    fun formatQueueSummary_handlesCountsAndAllShuffleRepeatCombinations() {
        assertEquals(
            "0 tracks · Shuffle Off · Repeat Off",
            formatQueueSummary(totalTracks = 0, shuffle = false, repeatMode = Player.REPEAT_MODE_OFF),
        )
        assertEquals(
            "0 tracks · Shuffle Off · Repeat Off",
            formatQueueSummary(totalTracks = -3, shuffle = false, repeatMode = Player.REPEAT_MODE_OFF),
        )
        assertEquals(
            "1 track · Shuffle Off · Repeat Off",
            formatQueueSummary(totalTracks = 1, shuffle = false, repeatMode = Player.REPEAT_MODE_OFF),
        )
        assertEquals(
            "1 track · Shuffle On · Repeat One",
            formatQueueSummary(totalTracks = 1, shuffle = true, repeatMode = Player.REPEAT_MODE_ONE),
        )
        assertEquals(
            "5 tracks · Shuffle Off · Repeat All",
            formatQueueSummary(totalTracks = 5, shuffle = false, repeatMode = Player.REPEAT_MODE_ALL),
        )
        assertEquals(
            "5 tracks · Shuffle On · Repeat All",
            formatQueueSummary(totalTracks = 5, shuffle = true, repeatMode = Player.REPEAT_MODE_ALL),
        )
        assertEquals(
            "5 tracks · Shuffle On · Repeat Off",
            formatQueueSummary(totalTracks = 5, shuffle = true, repeatMode = 99),
        )
    }

    @Test
    fun upcomingQueueIndices_linearOrderMatchesTailAfterCurrent() {
        assertEquals(listOf(1, 2, 3), upcomingQueueIndices(queueSize = 4, currentIndex = 0))
        assertEquals(listOf(2, 3), upcomingQueueIndices(queueSize = 4, currentIndex = 1))
        assertEquals(listOf(3), upcomingQueueIndices(queueSize = 4, currentIndex = 2))
        assertEquals(emptyList<Int>(), upcomingQueueIndices(queueSize = 4, currentIndex = 3))
    }

    @Test
    fun upcomingQueueIndices_repeatAllWrapsAroundWithoutIncludingCurrent() {
        assertEquals(
            listOf(1, 2, 3),
            upcomingQueueIndices(queueSize = 4, currentIndex = 0, repeatAll = true),
        )
        assertEquals(
            listOf(2, 3, 0),
            upcomingQueueIndices(queueSize = 4, currentIndex = 1, repeatAll = true),
        )
        assertEquals(
            listOf(3, 0, 1),
            upcomingQueueIndices(queueSize = 4, currentIndex = 2, repeatAll = true),
        )
        assertEquals(
            listOf(0, 1, 2),
            upcomingQueueIndices(queueSize = 4, currentIndex = 3, repeatAll = true),
        )
    }

    @Test
    fun upcomingQueueIndices_handlesEmptySingleTrackAndOutOfBoundsCurrent() {
        assertEquals(emptyList<Int>(), upcomingQueueIndices(queueSize = 0, currentIndex = 0))
        assertEquals(emptyList<Int>(), upcomingQueueIndices(queueSize = 1, currentIndex = 0))
        assertEquals(emptyList<Int>(), upcomingQueueIndices(queueSize = 1, currentIndex = 0, repeatAll = true))
        assertEquals(emptyList<Int>(), upcomingQueueIndices(queueSize = 4, currentIndex = -1))
        assertEquals(emptyList<Int>(), upcomingQueueIndices(queueSize = 4, currentIndex = 4))
        assertEquals(emptyList<Int>(), upcomingQueueIndices(queueSize = -2, currentIndex = 0))
    }

    @Test
    fun upcomingQueueIndices_keepsDistinctIndicesWhenQueueContainsDuplicateTracks() {
        val duplicateTrackIds = listOf(10L, 20L, 10L, 30L, 10L)
        assertEquals(
            listOf(2, 3, 4),
            upcomingQueueIndices(queueSize = duplicateTrackIds.size, currentIndex = 1, repeatAll = false),
        )
        assertEquals(
            listOf(2, 3, 4, 0),
            upcomingQueueIndices(queueSize = duplicateTrackIds.size, currentIndex = 1, repeatAll = true),
        )
    }

    @Test
    fun computeQueueMoveTarget_respectsBoundariesAndInvalidInputs() {
        val upcoming = listOf(2, 3, 0)
        assertNull(computeQueueMoveTarget(upcoming, queueIndex = 2, delta = -1))
        assertEquals(3, computeQueueMoveTarget(upcoming, queueIndex = 2, delta = 1))
        assertEquals(2, computeQueueMoveTarget(upcoming, queueIndex = 3, delta = -1))
        assertEquals(0, computeQueueMoveTarget(upcoming, queueIndex = 3, delta = 1))
        assertEquals(3, computeQueueMoveTarget(upcoming, queueIndex = 0, delta = -1))
        assertNull(computeQueueMoveTarget(upcoming, queueIndex = 0, delta = 1))

        assertNull(computeQueueMoveTarget(upcoming, queueIndex = 1, delta = -1)) // current track not in upcoming
        assertNull(computeQueueMoveTarget(upcoming, queueIndex = 1, delta = 1))
        assertNull(computeQueueMoveTarget(upcoming, queueIndex = 3, delta = 0))
        assertNull(computeQueueMoveTarget(emptyList(), queueIndex = 0, delta = 1))
        assertNull(computeQueueMoveTarget(listOf(1), queueIndex = 1, delta = -1))
        assertNull(computeQueueMoveTarget(listOf(1), queueIndex = 1, delta = 1))
    }

    @Test
    fun computeMediaItemMoveInsertionIndex_handlesSameSideAndWrapBoundarySwaps() {
        // Same side after currentIndex
        assertEquals(3, computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 0, fromIndex = 2, toIndex = 3))
        assertEquals(2, computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 0, fromIndex = 3, toIndex = 2))

        // Same side before currentIndex
        assertEquals(1, computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 3, fromIndex = 0, toIndex = 1))
        assertEquals(0, computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 3, fromIndex = 1, toIndex = 0))

        // Repeat-All wrap boundary between last index and 0
        assertEquals(1, computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 1, fromIndex = 3, toIndex = 0))
        assertEquals(2, computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 1, fromIndex = 0, toIndex = 3))
        assertEquals(1, computeMediaItemMoveInsertionIndex(queueSize = 3, currentIndex = 1, fromIndex = 2, toIndex = 0))
        assertEquals(1, computeMediaItemMoveInsertionIndex(queueSize = 3, currentIndex = 1, fromIndex = 0, toIndex = 2))

        // Verify simulated queue ordering keeps the current track intact and swaps wrapped neighbors
        val queue = mutableListOf("A", "B*", "C", "D")
        val forwardWrapInsert = computeMediaItemMoveInsertionIndex(queue.size, currentIndex = 1, fromIndex = 3, toIndex = 0)!!
        val movedTail = queue.removeAt(3)
        queue.add(forwardWrapInsert, movedTail)
        assertEquals(listOf("A", "D", "B*", "C"), queue)
        assertEquals(listOf("C", "A", "D"), upcomingQueueIndices(queue.size, 2, repeatAll = true).map { queue[it] })

        val queue2 = mutableListOf("A", "B*", "C", "D")
        val reverseWrapInsert = computeMediaItemMoveInsertionIndex(queue2.size, currentIndex = 1, fromIndex = 0, toIndex = 3)!!
        val movedHead = queue2.removeAt(0)
        queue2.add(reverseWrapInsert, movedHead)
        assertEquals(listOf("B*", "C", "A", "D"), queue2)
        assertEquals(listOf("C", "A", "D"), upcomingQueueIndices(queue2.size, 0, repeatAll = true).map { queue2[it] })
    }

    @Test
    fun computeMediaItemMoveInsertionIndex_rejectsCurrentTrackOutOfBoundsAndNonAdjacentWrap() {
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 1, fromIndex = 1, toIndex = 2))
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 1, fromIndex = 2, toIndex = 1))
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 1, fromIndex = 2, toIndex = 2))
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = -1, fromIndex = 0, toIndex = 1))
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 1, fromIndex = -1, toIndex = 2))
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 4, currentIndex = 1, fromIndex = 2, toIndex = 4))
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 1, currentIndex = 0, fromIndex = 0, toIndex = 0))
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 5, currentIndex = 2, fromIndex = 4, toIndex = 1))
        assertNull(computeMediaItemMoveInsertionIndex(queueSize = 5, currentIndex = 2, fromIndex = 0, toIndex = 3))
    }
}
