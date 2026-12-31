@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.postgres.vector.VectorMetric
import entkt.postgres.vector.hnsw
import entkt.postgres.vector.postgresVector
import entkt.postgres.vector.postgresVectorIndex
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class VecArticle : EntSchema("articles", clientName = "vecArticles") {
  override val id = EntId.long()
  val title by string("title")
  val embedding by postgresVector("embedding", dimensions = 1536).nullable()
  val embHnsw = postgresVectorIndex("idx_articles_embedding_hnsw", embedding).hnsw(VectorMetric.Cosine)
}

class PgVectorCodegenTest {

  private fun gen(): Map<String, String> {
    val s = VecArticle()
    EntSchema.resolveEdges(listOf(s))
    return EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
      .generateFileSpecs(listOf(s))
      .associate { it.name to it.toString().replace("\\s+".toRegex(), " ") }
  }

  @Test
  fun `entity exposes a PgVector property and imports the value type`() {
    val entity = gen().getValue("VecArticle")
    assertTrue("embedding: PgVector?" in entity, entity)
    assertTrue("import entkt.postgres.vector.PgVector" in entity, entity)
  }

  @Test
  fun `fromRow decodes the vector via a direct cast (driver owns decode)`() {
    val entity = gen().getValue("VecArticle")
    assertTrue("""embedding = row["embedding"] as PgVector?""" in entity, entity)
  }

  @Test
  fun `SCHEMA literal carries ColumnStorage Native for the vector column`() {
    val entity = gen().getValue("VecArticle")
    // kotlinpoet renders Int literals with digit-group underscores (1536 -> 1_536).
    assertTrue(
      """storage = ColumnStorage.Native(dialect = "postgres", typeName = "vector", sqlType = "vector(1536)", codec = "postgres.vector", requiredExtension = "vector", dimensions = 1_536)""" in entity,
      entity,
    )
  }

  @Test
  fun `SCHEMA literal carries the vector index metadata (access method + operator classes)`() {
    val entity = gen().getValue("VecArticle")
    assertTrue("""accessMethod = "hnsw"""" in entity, entity)
    assertTrue("""operatorClasses = listOf("vector_cosine_ops")""" in entity, entity)
  }

  @Test
  fun `create field validation checks the vector dimension`() {
    val callbacks = gen().getValue("VecArticleCreateCallbacks")
    assertTrue(
      "if (candidate.embedding != null && candidate.embedding.dimensions != 1_536) return listOf(ValidationViolation(\"embedding expects vector(1536)\", field = \"embedding\"))" in callbacks,
      callbacks,
    )
  }

  @Test
  fun `update reports a wrong vector dimension as a validation violation`() {
    val update = gen().getValue("VecArticleUpdateCallbacks").replace("\\s+".toRegex(), " ")
    assertTrue(
      "if (candidate.embedding != null && candidate.embedding.dimensions != 1_536) { " +
        "return UpdatePreparation.Invalid(listOf(ValidationViolation(" +
        "\"embedding expects vector(1536)\", field = \"embedding\"))) }" in update,
      update,
    )
    assertTrue("require(" !in update, update)
  }

  @Test
  fun `generated code for a vector column compiles`() {
    val schema = VecArticle()
    EntSchema.resolveEdges(listOf(schema))
    val generated = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
      .generateFileSpecs(listOf(schema))
      .toCompileTestSources()
    // The real PgVector is in the postgres module, which these tests do not depend on.
    val vectorType = SourceFile.kotlin(
      "PgVector.kt",
      """
      package entkt.postgres.vector

      class PgVector(val dimensions: Int)
      """.trimIndent(),
    )

    val result = compileSources(generated + vectorType)

    assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
  }
}
