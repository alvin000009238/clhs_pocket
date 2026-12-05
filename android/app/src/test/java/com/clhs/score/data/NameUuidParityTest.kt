package com.clhs.score.data

import com.clhs.score.shared.text.isCanonicalUuid
import com.clhs.score.shared.text.nameUuidFromBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class NameUuidParityTest {
    @Test
    fun legacyCountdownIdsMatchJavaNameUuidsSoMigratedEventsKeepTheirIds() {
        val inputs = listOf("", "a", "clhs-pocket:legacy-countdown:widget-1", "倒數".repeat(40), "x".repeat(55), "y".repeat(64))
        inputs.forEach { text ->
            val bytes = text.toByteArray(Charsets.UTF_8)
            assertEquals(text, UUID.nameUUIDFromBytes(bytes).toString(), nameUuidFromBytes(bytes))
        }
    }

    @Test
    fun personalEventIdsMustBeCanonicalLowercaseUuids() {
        assertTrue(isCanonicalUuid(UUID.randomUUID().toString()))
        assertFalse(isCanonicalUuid(UUID.randomUUID().toString().uppercase()))
        assertFalse(isCanonicalUuid("1-2-3-4-5"))
    }
}
