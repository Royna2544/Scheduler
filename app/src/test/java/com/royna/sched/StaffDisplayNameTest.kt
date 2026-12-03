package com.royna.sched

import org.junit.Assert.assertEquals
import org.junit.Test

class StaffDisplayNameTest {
    @Test fun savedNamePrecedesTheOriginalRosterEntry() {
        assertEquals("김민준 (소장)", staffDisplayName("소장", " 김민준 "))
        assertEquals("소장 (김민준)", staffDisplayName("김민준", "소장"))
    }

    @Test fun originalIsShownOnceWithoutADistinctSavedValue() {
        listOf(null, " ", " 사장 ").forEach { saved ->
            assertEquals("사장", staffDisplayName("사장", saved))
        }
    }
}
