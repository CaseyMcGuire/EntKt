@file:OptIn(entkt.query.EntktInternal::class)

package entkt.integrationtest

import entkt.integrationtest.ent.ArticleCreateCallbacks
import entkt.integrationtest.ent.ArticleCreateDraft
import entkt.integrationtest.ent.EntClient
import entkt.integrationtest.ent.Note
import entkt.integrationtest.ent.NoteCreateCallbacks
import entkt.integrationtest.ent.NoteCreateDraft
import entkt.integrationtest.ent.NoteDeleteCallbacks
import entkt.integrationtest.ent.ReminderCreateCallbacks
import entkt.integrationtest.ent.ReminderCreateDraft
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.NoopDriver
import entkt.runtime.mutation.FieldPatch
import entkt.runtime.privacy.ViewerContext
import entkt.types.Bytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Exercise actual generated conversions without allowing any storage I/O. */
class MutationCallbacksTest {
    private val client = EntClient(NoopDriver)
    private val viewerContext = ViewerContext.AsViewer(TestViewer.User(7L))

    @Test
    fun `hook conversion preserves its scope and maps required field-backed relationships`() {
        val callbacks = NoteCreateCallbacks(NoopDriver, client.hookClientScopeForInternalUse)
        val original = NoteCreateDraft().apply {
            body = "draft"
            writer = 7L
        }
        val beforeSave = callbacks.toBeforeSaveState(original).setBody("edited")
        val beforeCreate = callbacks.toBeforeCreateState(viewerContext, original, beforeSave).setWriter(9L)

        assertSame(viewerContext, beforeCreate.viewerContext)
        assertSame(client.hookClientScopeForInternalUse, beforeCreate.client)
        assertEquals("draft", original.body)
        assertEquals(7L, original.writer)
        assertTrue(callbacks.requiredInputViolations(beforeCreate).isEmpty())
        val prepared = callbacks.buildWriteCandidate(original, beforeCreate)
        assertEquals(mapOf("body" to "edited", "author_id" to 9L), prepared.values)
        assertEquals("edited", prepared.candidate.body)
        assertEquals(9L, prepared.candidate.writer)
        assertTrue(callbacks.fieldViolations(prepared.candidate).isEmpty())
    }

    @Test
    fun `nullable relationship conversion preserves unset versus explicit null`() {
        val callbacks = ReminderCreateCallbacks(NoopDriver, client.hookClientScopeForInternalUse)
        val original = ReminderCreateDraft().apply { body = "reminder" }
        val state = callbacks.toBeforeCreateState(viewerContext, original, callbacks.toBeforeSaveState(original))

        val cleared = state.setAssigneeId(null)

        assertIs<FieldPatch.Unset>(state.assigneeId)
        assertEquals(FieldPatch.Set(null), cleared.assigneeId)
        assertNull(callbacks.buildWriteCandidate(original, state).values["assignee_id"])
        assertNull(callbacks.buildWriteCandidate(original, cleared).values["assignee_id"])
    }

    @Test
    fun `preparation shares immutable bytes and uses the codec for mutable JSON`() {
        val codecCalls = mutableListOf<Pair<String, String>>()
        val driver = object : DatabaseDriver by NoopDriver {
            override fun <T> copyJsonValue(table: String, column: String, value: T): T {
                codecCalls += table to column
                return value
            }
        }
        val callbacks = ArticleCreateCallbacks(driver, client.hookClientScopeForInternalUse)
        val bytes = byteArrayOf(1, 2)
        val payload = Bytes.of(bytes)
        val draft = ArticleCreateDraft().apply {
            title = "article"
            published = false
            authorId = 7L
            this.payload = payload
        }

        val state = callbacks.toBeforeCreateState(viewerContext, draft, callbacks.toBeforeSaveState(draft))
        assertTrue(callbacks.requiredInputViolations(state).isEmpty())
        val prepared = callbacks.buildWriteCandidate(draft, state)
        bytes[0] = 9

        assertEquals(Bytes.of(byteArrayOf(1, 2)), prepared.candidate.payload)
        assertSame(payload, prepared.candidate.payload)
        assertSame(prepared.candidate.payload, prepared.values["payload"])
        assertEquals(listOf("articles" to "metadata", "articles" to "rects"), codecCalls)
    }

    @Test
    fun `delete callbacks map loaded fields without repository or driver access`() {
        val entity = Note(id = 1L, body = "note", writer = 7L)

        val candidate = NoteDeleteCallbacks.toCandidate(entity)

        assertEquals(entity.body, candidate.body)
        assertEquals(entity.writer, candidate.writer)
    }
}
