package com.fahadali.oneos.core.model

import org.junit.Assert.*
import org.junit.Test

class SuperStickyPolicyTest {
    @Test fun calculatesReportedHeadroom() {
        assertEquals(2147483648L, SuperStickyPolicy.capacity("10737418240", "8589934592")?.reportedHeadroom)
        assertEquals(0L, SuperStickyPolicy.capacity("100", "100")?.reportedHeadroom)
    }

    @Test fun rejectsMissingOrInvalidMetadata() {
        for ((total, used) in listOf(null to "1", "100" to null, "0" to "0", "100" to "-1",
            "100" to "101", "1.2" to "1", "9223372036854775808" to "0")) {
            assertNull(SuperStickyPolicy.capacity(total, used))
        }
    }
}
