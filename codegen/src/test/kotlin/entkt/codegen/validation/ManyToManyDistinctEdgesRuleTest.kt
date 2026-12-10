package entkt.codegen.validation

import entkt.schema.BelongsToHandle
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.reflect.KProperty1
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ManyToManyDistinctEdgesRuleTest {

    /** A person related to other people through [Friendship]. A test names the junction edge to the other person. */
    private class Person(
        targetEdge: KProperty1<Friendship, BelongsToHandle<*>>,
    ) : EntSchema("people", clientName = "people") {
        override val id = EntId.long()
        val friends by manyToMany<Person>().throughEntity<Friendship>(Friendship::person, targetEdge)
    }

    private class Friendship : EntSchema("friendships", clientName = "friendships") {
        override val id = EntId.long()
        val person by belongsTo<Person>("person_id")
        val friend by belongsTo<Person>("friend_id")

        /** The same edge as [person] under a second property, so edge resolution sees two properties. */
        internal val samePerson = person
    }

    @Test
    fun `a relationship through two junction edges is valid`() {
        val result = validate(Person(Friendship::friend))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a relationship that names one junction edge twice is reported`() {
        val result = validate(Person(Friendship::samePerson))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Person': M2M edge \"friends\" (storage \"friends\"): sourceEdge and targetEdge resolved to " +
                "the same junction edge \"person\" on Friendship — the two refs must be distinct.",
        )
    }

    private fun validate(person: Person): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(person, Friendship()))

        return ManyToManyDistinctEdgesRule.validate(person)
    }
}
