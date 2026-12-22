package com.nothing.enhancer.hooks

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkProfileScreenshotPolicyTest {
    private open class FakeTaskInfo(var userId: Int)
    private class FakeRootTaskInfo(userId: Int, val childTaskUserIds: IntArray?) : FakeTaskInfo(userId)

    @Test fun redirectsOnlyManagedProfileUsersAndResolvesParentOrPrimary() {
        assertEquals(0, WorkProfileScreenshotHooks.resolveTargetUserId(10, isManagedProfile = true, parentUserId = 0))
        assertEquals(11, WorkProfileScreenshotHooks.resolveTargetUserId(12, isManagedProfile = true, parentUserId = 11))
        assertEquals(0, WorkProfileScreenshotHooks.resolveTargetUserId(10, isManagedProfile = true, parentUserId = null))
        assertEquals(0, WorkProfileScreenshotHooks.resolveTargetUserId(10, isManagedProfile = true, parentUserId = -1))
        assertEquals(0, WorkProfileScreenshotHooks.resolveTargetUserId(10, isManagedProfile = true, parentUserId = 10))
        assertNull(WorkProfileScreenshotHooks.resolveTargetUserId(0, isManagedProfile = true, parentUserId = null))
        assertNull(WorkProfileScreenshotHooks.resolveTargetUserId(-1, isManagedProfile = true, parentUserId = 0))
        assertNull(WorkProfileScreenshotHooks.resolveTargetUserId(10, isManagedProfile = false, parentUserId = 0))
        assertNull(WorkProfileScreenshotHooks.resolveTargetUserId(15, isManagedProfile = false, parentUserId = 0))
    }

    @Test fun remapsOnlyManagedProfileIdsInRootTaskInfo() {
        val resolve: (Int) -> Int? = { uid ->
            when (uid) {
                10 -> 0
                12 -> 11
                else -> null
            }
        }
        val workTask = FakeRootTaskInfo(userId = 10, childTaskUserIds = intArrayOf(10, 15, 0, 12))
        WorkProfileScreenshotHooks.remapTaskUsers(workTask, resolve)
        assertEquals(0, workTask.userId)
        assertArrayEquals(intArrayOf(0, 15, 0, 11), workTask.childTaskUserIds)

        val privateTask = FakeRootTaskInfo(userId = 15, childTaskUserIds = intArrayOf(15))
        WorkProfileScreenshotHooks.remapTaskUsers(privateTask, resolve)
        assertEquals(15, privateTask.userId)
        assertArrayEquals(intArrayOf(15), privateTask.childTaskUserIds)
    }
}
