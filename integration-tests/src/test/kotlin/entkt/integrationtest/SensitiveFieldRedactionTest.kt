package entkt.integrationtest

import entkt.integrationtest.ent.User
import entkt.integrationtest.ent.UserUpdatePatch
import entkt.integrationtest.ent.UserWriteCandidate
import entkt.runtime.mutation.FieldPatch
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SensitiveFieldRedactionTest {
    @Test
    fun `entity and validation inputs mask the sensitive value in their string representations`() {
        val token = "demo-only"
        val user = User(id = 7L, name = "Ada", email = "ada@example.test", apiToken = token)
        val candidate = UserWriteCandidate(user.name, user.email, token)
        val patch = UserUpdatePatch(name = FieldPatch.Set(user.name), apiToken = FieldPatch.Set(token))

        for (text in listOf(user.toString(), candidate.toString())) {
            assertContains(text, "apiToken=<redacted by EntKt>")
            assertFalse(token in text)
        }
        assertContains(candidate.toString(), "name=Ada")
        val patchText = patch.toString()
        assertContains(patchText, "apiToken=Set(value=<redacted by EntKt>)")
        assertContains(patchText, "name=Set(value=Ada)")
        assertFalse(token in patchText)
    }

    @Test
    fun `sensitive patches show whether a value was assigned and mask explicit nulls`() {
        val unset = UserUpdatePatch()
        val cleared = UserUpdatePatch(apiToken = FieldPatch.Set(null))
        val token = "x"
        val assigned = UserUpdatePatch(apiToken = FieldPatch.Set(token))

        assertContains(unset.toString(), "apiToken=Unset")
        val assignedText = assigned.toString()
        assertContains(assignedText, "apiToken=Set(value=<redacted by EntKt>)")
        assertEquals(assignedText, cleared.toString())
        assertFalse(token in assignedText)
    }
}
