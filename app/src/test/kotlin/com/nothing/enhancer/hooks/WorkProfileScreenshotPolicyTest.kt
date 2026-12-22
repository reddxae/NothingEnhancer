package com.nothing.enhancer.hooks

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun workFlashDisableReasonAndEffectiveStateFollowGlobalAndPersonalSavingPriority() {
        assertNull(WorkProfileScreenshotPolicy.workFlashDisableReason(disableFlash = false, saveWorkToPrimary = false))
        assertEquals(
            WorkFlashDisableReason.PERSONAL_SAVING_ENABLED,
            WorkProfileScreenshotPolicy.workFlashDisableReason(disableFlash = false, saveWorkToPrimary = true),
        )
        assertEquals(
            WorkFlashDisableReason.GLOBAL_DISABLED,
            WorkProfileScreenshotPolicy.workFlashDisableReason(disableFlash = true, saveWorkToPrimary = false),
        )
        assertEquals(
            WorkFlashDisableReason.GLOBAL_DISABLED,
            WorkProfileScreenshotPolicy.workFlashDisableReason(disableFlash = true, saveWorkToPrimary = true),
        )

        assertTrue(WorkProfileScreenshotPolicy.isWorkFlashEnabled(disableFlash = false, saveWorkToPrimary = false, workFlash = true))
        assertFalse(WorkProfileScreenshotPolicy.isWorkFlashEnabled(disableFlash = false, saveWorkToPrimary = false, workFlash = false))
        assertFalse(WorkProfileScreenshotPolicy.isWorkFlashEnabled(disableFlash = false, saveWorkToPrimary = true, workFlash = true))
        assertFalse(WorkProfileScreenshotPolicy.isWorkFlashEnabled(disableFlash = true, saveWorkToPrimary = false, workFlash = true))
        assertFalse(WorkProfileScreenshotPolicy.isWorkFlashEnabled(disableFlash = true, saveWorkToPrimary = true, workFlash = true))
    }

    @Test fun suppressFullscreenFlashSkipsOnlyNativeWorkProfileIsolatedCapture() {
        assertFalse(WorkProfileScreenshotPolicy.shouldSuppressFullscreenFlash(false, false, false))
        assertFalse(WorkProfileScreenshotPolicy.shouldSuppressFullscreenFlash(false, true, true))
        assertTrue(WorkProfileScreenshotPolicy.shouldSuppressFullscreenFlash(true, false, false))
        assertFalse(WorkProfileScreenshotPolicy.shouldSuppressFullscreenFlash(true, false, true))
        assertTrue(WorkProfileScreenshotPolicy.shouldSuppressFullscreenFlash(true, true, true))
        assertTrue(WorkProfileScreenshotPolicy.shouldSuppressFullscreenFlash(true, true, false))

        assertEquals(15, WorkProfileScreenshotPolicy.resolveFlashlessOwnerUserId(visiblePrivateUserId = 15, defaultOwnerUserId = 0))
        assertEquals(0, WorkProfileScreenshotPolicy.resolveFlashlessOwnerUserId(visiblePrivateUserId = null, defaultOwnerUserId = 0))
        assertEquals(11, WorkProfileScreenshotPolicy.resolveFlashlessOwnerUserId(visiblePrivateUserId = null, defaultOwnerUserId = 11))
        assertEquals(0, WorkProfileScreenshotPolicy.resolveFlashlessOwnerUserId(visiblePrivateUserId = 0, defaultOwnerUserId = -1))
    }
}
