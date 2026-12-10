package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.ManyToManyBuilder
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ManyToManyWriteModelRuleTest {

    /** One side of a relationship that both sides declare, each the way a test says. */
    private class User(
        declareGroups: (ManyToManyBuilder<Group>) -> ManyToManyBuilder<Group>,
    ) : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
        val groups by declareGroups(manyToMany<Group>())
    }

    private class Group(
        declareUsers: (ManyToManyBuilder<User>) -> ManyToManyBuilder<User>,
    ) : EntSchema("groups", clientName = "groups") {
        override val id = EntId.long()
        val users by declareUsers(manyToMany<User>())
    }

    private class Membership : EntSchema("memberships", clientName = "memberships") {
        override val id = EntId.long()
        val user by belongsTo<User>("user_id")
        val group by belongsTo<Group>("group_id")
    }

    /** A schema with two relationships through one junction, each declared the way a test says. */
    private class Project(
        declareAssignees: (ManyToManyBuilder<Person>) -> ManyToManyBuilder<Person>,
        declareReviewers: (ManyToManyBuilder<Person>) -> ManyToManyBuilder<Person>,
    ) : EntSchema("projects", clientName = "projects") {
        override val id = EntId.long()
        val assignees by declareAssignees(manyToMany<Person>())
        val reviewers by declareReviewers(manyToMany<Person>())
    }

    private class Person : EntSchema("people", clientName = "people") {
        override val id = EntId.long()
    }

    private class Assignment : EntSchema("assignments", clientName = "assignments") {
        override val id = EntId.long()
        val project by belongsTo<Project>("project_id")
        val assignee by belongsTo<Person>("assignee_id")
        val reviewer by belongsTo<Person>("reviewer_id")
    }

    @Test
    fun `both sides declared with throughEntity are valid`() {
        val user = User { it.throughEntity<Membership>(Membership::user, Membership::group) }
        val group = Group { it.throughEntity<Membership>(Membership::group, Membership::user) }

        val result = validate(user, group, Membership())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `both sides declared with throughLink are valid`() {
        val user = User { it.throughLink<Membership>(Membership::user, Membership::group) }
        val group = Group { it.throughLink<Membership>(Membership::group, Membership::user) }

        val result = validate(user, group, Membership())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `one side declared with throughLink and the other with throughEntity is reported`() {
        val user = User { it.throughLink<Membership>(Membership::user, Membership::group) }
        val group = Group { it.throughEntity<Membership>(Membership::group, Membership::user) }

        val result = validate(user, group, Membership())

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "Mixed M2M write models")
        assertContains(reason, "junction 'Membership' with edge pair {user, group}")
        assertContains(reason, "throughLink on 'User.groups'")
        assertContains(reason, "throughEntity on 'Group.users'")
    }

    @Test
    fun `one edge pair declared twice with different write models is reported`() {
        val project = Project(
            declareAssignees = { it.throughLink<Assignment>(Assignment::project, Assignment::assignee) },
            declareReviewers = { it.throughEntity<Assignment>(Assignment::project, Assignment::assignee) },
        )

        val result = validate(project, Person(), Assignment())

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "Mixed M2M write models")
        assertContains(reason, "throughLink on 'Project.assignees'")
        assertContains(reason, "throughEntity on 'Project.reviewers'")
    }

    @Test
    fun `relationships over different edge pairs may use different write models`() {
        val project = Project(
            declareAssignees = { it.throughLink<Assignment>(Assignment::project, Assignment::assignee) },
            declareReviewers = { it.throughEntity<Assignment>(Assignment::project, Assignment::reviewer) },
        )

        val result = validate(project, Person(), Assignment())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    private fun validate(vararg schemas: EntSchema): SchemaValidationResult {
        val schemaList = schemas.toList()
        EntSchema.resolveEdges(schemaList)

        return ManyToManyWriteModelRule.validate(schemaList)
    }
}
