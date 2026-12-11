package entkt.runtime.mutation

import kotlin.test.Test
import kotlin.test.assertEquals

class FieldPatchTest {
    @Test
    fun `redacted text shows the patch state without formatting the assigned value`() {
        val sensitive = object {
            override fun toString(): String = error("Sensitive value was formatted")
        }
        val redactedSet = "Set(value=<redacted by EntKt>)"

        assertEquals("Unset", FieldPatch.Unset.toRedactedString())
        assertEquals(redactedSet, FieldPatch.Set(null).toRedactedString())
        assertEquals(redactedSet, FieldPatch.Set(sensitive).toRedactedString())
    }
}
