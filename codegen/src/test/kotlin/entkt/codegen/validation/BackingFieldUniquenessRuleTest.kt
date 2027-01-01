package entkt.codegen.validation

import entkt.schema.BelongsToBuilder
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.LongFieldBuilder
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class BackingFieldUniquenessRuleTest {

  private class Owner : EntSchema("owners", clientName = "owners") {
    override val id = EntId.long()
  }

  /** An edge stored in a field, neither of them unique unless a test passes a modifier. */
  private class Pet(
    modifyOwnerId: (LongFieldBuilder) -> LongFieldBuilder = { it },
    modifyOwner: (BelongsToBuilder<Owner>) -> BelongsToBuilder<Owner> = { it },
  ) : EntSchema("pets", clientName = "pets") {
    override val id = EntId.long()
    val ownerId by modifyOwnerId(long("owner_id"))
    val owner by modifyOwner(belongsTo<Owner>("owner_id").field(ownerId))
  }

  @Test
  fun `an edge and a backing field that are not unique are valid`() {
    val result = validate(Pet())

    assertEquals(SchemaValidationResult.Valid, result)
  }

  @Test
  fun `a unique edge stored in a unique field is valid`() {
    val result = validate(Pet(modifyOwnerId = { it.uniqueIndex() }, modifyOwner = { it.uniqueIndex() }))

    assertEquals(SchemaValidationResult.Valid, result)
  }

  @Test
  fun `a unique edge stored in a field that is not unique is valid`() {
    val result = validate(Pet(modifyOwner = { it.uniqueIndex() }))

    assertEquals(SchemaValidationResult.Valid, result)
  }

  @Test
  fun `a unique backing field on an edge that is not unique is reported`() {
    val result = validate(Pet(modifyOwnerId = { it.uniqueIndex() }))

    assertIs<SchemaValidationResult.Invalid>(result)
    assertContains(
      result.reasons.single(),
      "Schema 'Pet': edge 'owner' (storage 'owner') does not declare .uniqueIndex() but its backing field " +
        "'ownerId' (column 'owner_id') has a unique index",
    )
  }

  @Test
  fun `a unique edge and a unique backing field that name the index differently are reported`() {
    val differentDeclarations = listOf<Pair<String?, String?>>(
      "pets_owner_key" to "pets_owner_id_key",
      "pets_owner_key" to null,
      null to "pets_owner_id_key",
    )

    for ((edgeIndexName, fieldIndexName) in differentDeclarations) {
      val result = validate(
        Pet(modifyOwnerId = { it.uniqueIndex(fieldIndexName) }, modifyOwner = { it.uniqueIndex(edgeIndexName) }),
      )

      assertIs<SchemaValidationResult.Invalid>(result, "$edgeIndexName and $fieldIndexName")
      assertContains(
        result.reasons.single(),
        "Schema 'Pet': edge 'owner' (storage 'owner') and its backing field 'ownerId' (column 'owner_id') " +
          "declare different unique indexes",
      )
    }
  }

  @Test
  fun `a unique edge and a unique backing field that name the index the same are valid`() {
    val result = validate(
      Pet(modifyOwnerId = { it.uniqueIndex("pets_owner_key") }, modifyOwner = { it.uniqueIndex("pets_owner_key") }),
    )

    assertEquals(SchemaValidationResult.Valid, result)
  }

  private fun validate(pet: Pet): SchemaValidationResult {
    EntSchema.resolveEdges(listOf(Owner(), pet))

    return BackingFieldUniquenessRule.validate(pet)
  }
}
