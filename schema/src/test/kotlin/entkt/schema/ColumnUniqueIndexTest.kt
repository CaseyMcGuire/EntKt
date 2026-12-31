package entkt.schema

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class UniqueIndexAccount : EntSchema("accounts", clientName = "uniqueIndexAccounts") {
  override val id = EntId.long()
  val email by string("email").uniqueIndex("accounts_email_key")
  val handle by string("handle").uniqueIndex()
  val displayName by string("display_name")
}

private class UniqueIndexProfile : EntSchema("profiles", clientName = "uniqueIndexProfiles") {
  override val id = EntId.long()
  val account by belongsTo<UniqueIndexAccount>("account_id").uniqueIndex("profiles_account_id_key")
  val backupAccount by belongsTo<UniqueIndexAccount>("backup_account_id").nullable().uniqueIndex()
  val referrer by belongsTo<UniqueIndexAccount>("referrer_id").nullable()
}

class ColumnUniqueIndexTest {

  @Test
  fun `uniqueIndex records the declared name on a field`() {
    val fields = UniqueIndexAccount().fields().associateBy { it.name }

    assertEquals(ColumnUniqueIndex("accounts_email_key"), fields.getValue("email").uniqueIndex)
    assertEquals(ColumnUniqueIndex(name = null), fields.getValue("handle").uniqueIndex)
    assertNull(fields.getValue("display_name").uniqueIndex)
  }

  @Test
  fun `uniqueIndex records the declared name on a belongsTo edge`() {
    val account = UniqueIndexAccount()
    val profile = UniqueIndexProfile()
    EntSchema.resolveEdges(listOf(account, profile))
    val edgeKinds = profile.edges().associate { it.declarationName to it.kind as EdgeKind.BelongsTo }

    assertEquals(ColumnUniqueIndex("profiles_account_id_key"), edgeKinds.getValue("account").uniqueIndex)
    assertEquals(ColumnUniqueIndex(name = null), edgeKinds.getValue("backupAccount").uniqueIndex)
    assertNull(edgeKinds.getValue("referrer").uniqueIndex)
  }

  @Test
  fun `resolveName gives the declared name, or the default built from the table and column`() {
    assertEquals("accounts_email_key", ColumnUniqueIndex("accounts_email_key").resolveName("accounts", "email"))
    assertEquals("idx_accounts_email_unique", ColumnUniqueIndex().resolveName("accounts", "email"))
  }

  @Test
  fun `uniqueIndex rejects a name that index() would reject`() {
    for (name in listOf("", "Accounts_Email", "accounts-email", "_accounts_email")) {
      val failure = assertFailsWith<IllegalArgumentException>(name) {
        object : EntSchema("widgets", clientName = "widgets") {
          override val id = EntId.long()
          val email by string("email").uniqueIndex(name)
        }
      }

      assertTrue("Index name '$name' is not valid" in failure.message.orEmpty(), failure.message)
    }
  }
}
