package entkt.codegen.validation

import entkt.schema.BelongsToHandle
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.reflect.KProperty1
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ManyToManyJunctionEdgeTargetRuleTest {

    /** A user related to tags through [UserTag]. A test names the junction's source and target edges. */
    private class User(
        sourceEdge: KProperty1<UserTag, BelongsToHandle<*>>,
        targetEdge: KProperty1<UserTag, BelongsToHandle<*>>,
    ) : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
        val tags by manyToMany<Tag>().throughEntity<UserTag>(sourceEdge, targetEdge)
    }

    private class Tag : EntSchema("tags", clientName = "tags") {
        override val id = EntId.long()
    }

    private class Team : EntSchema("teams", clientName = "teams") {
        override val id = EntId.long()
    }

    private class UserTag : EntSchema("user_tags", clientName = "userTags") {
        override val id = EntId.long()
        val user by belongsTo<User>("user_id")
        val tag by belongsTo<Tag>("tag_id")
        val team by belongsTo<Team>("team_id")
    }

    @Test
    fun `junction edges that target the declaring schema and the target are valid`() {
        val result = validate(User(UserTag::user, UserTag::tag))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a source edge that targets another schema is reported`() {
        val result = validate(User(UserTag::team, UserTag::tag))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'User': manyToMany edge 'tags': sourceEdge 'team' on UserTag targets Team, not the declaring " +
                "schema User — pass the junction belongsTo that points back at the schema declaring this manyToMany.",
        )
    }

    @Test
    fun `a target edge that targets another schema is reported`() {
        val result = validate(User(UserTag::user, UserTag::team))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'User': manyToMany edge 'tags': targetEdge 'team' on UserTag targets Team, not the M2M target " +
                "Tag — pass the junction belongsTo that points at the manyToMany<Target> type parameter.",
        )
    }

    private fun validate(user: User): SchemaValidationResult {
        EntSchema.resolveEdges(listOf(user, Tag(), Team(), UserTag()))

        return ManyToManyJunctionEdgeTargetRule.validate(user)
    }
}
