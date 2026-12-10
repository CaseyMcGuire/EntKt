package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.ManyToManyBuilder
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ManyToManyOrientationRuleTest {

    private class User : EntSchema("users", clientName = "users") {
        override val id = EntId.long()
        val groups by manyToMany<Group>().throughEntity<Membership>(Membership::user, Membership::group)
    }

    private class Group : EntSchema("groups", clientName = "groups") {
        override val id = EntId.long()
        val users by manyToMany<User>().throughEntity<Membership>(Membership::group, Membership::user)
    }

    private class Membership : EntSchema("memberships", clientName = "memberships") {
        override val id = EntId.long()
        val user by belongsTo<User>("user_id")
        val group by belongsTo<Group>("group_id")
    }

    /** A schema whose two relationships both point back at it, with the source and target edges swapped. */
    private class Account : EntSchema("accounts", clientName = "accounts") {
        override val id = EntId.long()
        val following by manyToMany<Account>().throughEntity<Follow>(Follow::follower, Follow::followed)
        val followers by manyToMany<Account>().throughEntity<Follow>(Follow::followed, Follow::follower)
    }

    private class Follow : EntSchema("follows", clientName = "follows") {
        override val id = EntId.long()
        val follower by belongsTo<Account>("follower_id")
        val followed by belongsTo<Account>("followed_id")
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
    fun `two sides with the edges swapped are valid`() {
        val result = validate(User(), Group(), Membership())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `one schema declaring both directions of a relationship with itself is valid`() {
        val result = validate(Account(), Follow())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `relationships over different edge pairs are valid`() {
        val project = Project(
            declareAssignees = { it.throughEntity<Assignment>(Assignment::project, Assignment::assignee) },
            declareReviewers = { it.throughEntity<Assignment>(Assignment::project, Assignment::reviewer) },
        )

        val result = validate(project, Person(), Assignment())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `one edge pair declared twice in the same direction is reported`() {
        val project = Project(
            declareAssignees = { it.throughEntity<Assignment>(Assignment::project, Assignment::assignee) },
            declareReviewers = { it.throughEntity<Assignment>(Assignment::project, Assignment::assignee) },
        )

        val result = validate(project, Person(), Assignment())

        assertIs<SchemaValidationResult.Invalid>(result)
        val reason = result.reasons.single()
        assertContains(reason, "Same-orientation alias M2M declarations on junction 'Assignment'")
        assertContains(reason, "orientation key (project, assignee)")
        assertContains(reason, "'Project.assignees' (storage 'assignees'), 'Project.reviewers' (storage 'reviewers')")
    }

    @Test
    fun `the same direction declared twice with throughLink is reported`() {
        val project = Project(
            declareAssignees = { it.throughLink<Assignment>(Assignment::project, Assignment::assignee) },
            declareReviewers = { it.throughLink<Assignment>(Assignment::project, Assignment::assignee) },
        )

        val result = validate(project, Person(), Assignment())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Same-orientation alias M2M declarations on junction 'Assignment'")
    }

    @Test
    fun `the same direction declared twice is reported even when the write models differ`() {
        val project = Project(
            declareAssignees = { it.throughLink<Assignment>(Assignment::project, Assignment::assignee) },
            declareReviewers = { it.throughEntity<Assignment>(Assignment::project, Assignment::assignee) },
        )

        val result = validate(project, Person(), Assignment())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "Same-orientation alias M2M declarations on junction 'Assignment'")
    }

    private fun validate(vararg schemas: EntSchema): SchemaValidationResult {
        val schemaList = schemas.toList()
        EntSchema.resolveEdges(schemaList)

        return ManyToManyOrientationRule.validate(schemaList)
    }
}
