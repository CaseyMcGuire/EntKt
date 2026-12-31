package entkt.codegen

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertTrue

private class NamedIndexAccount : EntSchema("accounts", clientName = "namedIndexAccounts") {
  override val id = EntId.long()
  val email by string("email").uniqueIndex("accounts_email_key")
  val handle by string("handle").uniqueIndex()
  val displayName by string("display_name")
}

private class NamedIndexProfile : EntSchema("profiles", clientName = "namedIndexProfiles") {
  override val id = EntId.long()
  val account by belongsTo<NamedIndexAccount>("account_id").uniqueIndex("profiles_account_id_key")
}

class ColumnUniqueIndexCodegenTest {

  @Test
  fun `the SCHEMA constant carries each column's unique index and its declared name`() {
    val schemas = listOf(NamedIndexAccount(), NamedIndexProfile())
    EntSchema.resolveEdges(schemas)
    val nameToSource = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
      .generateFileSpecs(schemas)
      .associate { it.name to it.toString().replace("\\s+".toRegex(), " ") }
    val account = nameToSource.getValue("NamedIndexAccount")
    val profile = nameToSource.getValue("NamedIndexProfile")

    assertTrue(
      "ColumnMetadata(name = \"email\", fieldType = FieldType.STRING, isNullable = false, isPrimaryKey = false, " +
        "uniqueIndex = ColumnUniqueIndex(name = \"accounts_email_key\"))" in account,
      account,
    )
    assertTrue(
      "ColumnMetadata(name = \"handle\", fieldType = FieldType.STRING, isNullable = false, isPrimaryKey = false, " +
        "uniqueIndex = ColumnUniqueIndex())" in account,
      account,
    )
    assertTrue(
      "ColumnMetadata(name = \"display_name\", fieldType = FieldType.STRING, isNullable = false, " +
        "isPrimaryKey = false)" in account,
      account,
    )
    assertTrue(
      "isPrimaryKey = false, uniqueIndex = ColumnUniqueIndex(name = \"profiles_account_id_key\"), foreignKey = " in
        profile,
      profile,
    )
  }
}
