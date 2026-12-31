package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UniqueIndexNameRuleTest {

  private class User : EntSchema("users", clientName = "users") {
    override val id = EntId.int()
    val email by string("email")
    val byEmail = index("idx_users_email", email)
  }

  /** A unique field has the index `idx_members_email_unique`, which no index here declares. */
  private class Member : EntSchema("members", clientName = "members") {
    override val id = EntId.int()
    val email by string("email").uniqueIndex()
  }

  /** A unique field whose index takes the name a test gives it. */
  private class Guest(emailIndexName: String) : EntSchema("guests", clientName = "guests") {
    override val id = EntId.int()
    val email by string("email").uniqueIndex(emailIndexName)
  }

  /** A schema whose one index takes the name a test gives it. */
  private class Org(indexName: String) : EntSchema("orgs", clientName = "orgs") {
    override val id = EntId.int()
    val name by string("name")
    val byName = index(indexName, name)
  }

  /** A schema whose two indexes take the names a test gives them. */
  private class Team(nameIndexName: String, slugIndexName: String) : EntSchema("teams", clientName = "teams") {
    override val id = EntId.int()
    val name by string("name")
    val slug by string("slug")
    val byName = index(nameIndexName, name)
    val bySlug = index(slugIndexName, slug)
  }

  @Test
  fun `index names that no other table or index uses are valid`() {
    val result = UniqueIndexNameRule.validate(listOf(User(), Member(), Org("idx_orgs_name")))

    assertEquals(SchemaValidationResult.Valid, result)
  }

  @Test
  fun `an index named like a table is reported`() {
    val result = UniqueIndexNameRule.validate(listOf(User(), Org("users")))

    assertIs<SchemaValidationResult.Invalid>(result)
    assertContains(
      result.reasons.single(),
      "Index name 'users' on schema 'Org' collides with table 'User' — relation names must be globally unique",
    )
  }

  @Test
  fun `an index named like an index on another table is reported`() {
    val result = UniqueIndexNameRule.validate(listOf(User(), Org("idx_users_email")))

    assertIs<SchemaValidationResult.Invalid>(result)
    assertContains(
      result.reasons.single(),
      "Index name 'idx_users_email' on schema 'Org' collides with index 'idx_users_email' on 'User'",
    )
  }

  @Test
  fun `two indexes on one table with the same name are reported`() {
    val result = UniqueIndexNameRule.validate(listOf(Team("idx_teams", "idx_teams")))

    assertIs<SchemaValidationResult.Invalid>(result)
    assertContains(
      result.reasons.single(),
      "Index name 'idx_teams' on schema 'Team' collides with index 'idx_teams' on 'Team'",
    )
  }

  @Test
  fun `an index named like a column's default unique index name is reported`() {
    val result = UniqueIndexNameRule.validate(listOf(Member(), Org("idx_members_email_unique")))

    assertIs<SchemaValidationResult.Invalid>(result)
    assertContains(
      result.reasons.single(),
      "Index name 'idx_members_email_unique' on schema 'Org' collides with " +
        "unique index 'idx_members_email_unique' on 'Member'",
    )
  }

  @Test
  fun `a column's declared unique index name that another index has is reported`() {
    val result = UniqueIndexNameRule.validate(listOf(Org("idx_shared"), Guest("idx_shared")))

    assertIs<SchemaValidationResult.Invalid>(result)
    assertContains(
      result.reasons.single(),
      "Unique index 'idx_shared' for column 'email' on schema 'Guest' collides with index 'idx_shared' on 'Org'",
    )
  }

  @Test
  fun `a column's declared unique index name frees the default name for another index`() {
    val result = UniqueIndexNameRule.validate(listOf(Guest("guests_email_key"), Org("idx_guests_email_unique")))

    assertEquals(SchemaValidationResult.Valid, result)
  }
}
