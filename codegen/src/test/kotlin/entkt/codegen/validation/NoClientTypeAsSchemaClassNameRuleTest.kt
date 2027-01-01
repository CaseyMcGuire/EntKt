package entkt.codegen.validation

import entkt.codegen.EntGenerator
import entkt.codegen.TEST_VIEWER_TYPE
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoClientTypeAsSchemaClassNameRuleTest {

  private class Ledger : EntSchema("ledgers", clientName = "ledgers") {
    override val id = EntId.int()
  }

  private class EntClient : EntSchema("reserved_a", clientName = "reservedA") {
    override val id = EntId.int()
  }

  private class EntClientConfig : EntSchema("reserved_b", clientName = "reservedB") {
    override val id = EntId.int()
  }

  private class EntClientHooks : EntSchema("reserved_c", clientName = "reservedC") {
    override val id = EntId.int()
  }

  private class EntClientPolicies : EntSchema("reserved_d", clientName = "reservedD") {
    override val id = EntId.int()
  }

  private class EntClientInterceptors : EntSchema("reserved_e", clientName = "reservedE") {
    override val id = EntId.int()
  }

  private class ReadOnlyEntClient : EntSchema("reserved_f", clientName = "reservedF") {
    override val id = EntId.int()
  }

  private class ReadWriteEntClient : EntSchema("reserved_g", clientName = "reservedG") {
    override val id = EntId.int()
  }

  @Test
  fun `a schema class with an ordinary name is valid`() {
    val result = NoClientTypeAsSchemaClassNameRule.validate(Ledger())

    assertEquals(SchemaValidationResult.Valid, result)
  }

  @Test
  fun `a schema class named like any generated client type is reported`() {
    val schemasNamedLikeClientTypes = listOf(
      EntClient(), EntClientConfig(), EntClientHooks(), EntClientPolicies(), EntClientInterceptors(),
      ReadOnlyEntClient(), ReadWriteEntClient(),
    )
    val ledger = Ledger()
    EntSchema.resolveEdges(listOf(ledger))
    val generatedClientTypeNames = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
      .generateFileSpecs(listOf(ledger))
      .map { it.name }
      .filter { !it.startsWith("Ledger") }
      .toSet()

    assertEquals(generatedClientTypeNames, schemasNamedLikeClientTypes.map { it::class.simpleName }.toSet())
    for (schema in schemasNamedLikeClientTypes) {
      val result = NoClientTypeAsSchemaClassNameRule.validate(schema)

      assertIs<SchemaValidationResult.Invalid>(result, schema::class.simpleName)
      assertContains(
        result.reasons.single(),
        "Schema '${schema::class.simpleName}': the schema class name is the name of a generated client type",
      )
    }
  }
}
