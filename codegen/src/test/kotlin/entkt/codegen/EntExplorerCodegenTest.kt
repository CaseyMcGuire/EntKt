package entkt.codegen

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private enum class Tier { FREE, PRO }

private class ExplorerUser : EntSchema("explorer_users", clientName = "explorerUsers") {
  override val id = EntId.long()
  val name by string("name")
  val secret by string("secret").sensitive()
  val tier by enum<Tier>("tier")
  val bio by string("bio").nullable()
  val posts by hasMany<ExplorerPost>()
}

private class ExplorerPost : EntSchema("explorer_posts", clientName = "explorerPosts") {
  override val id = EntId.long()
  val title by string("title")
  val author by belongsTo<ExplorerUser>("author_id").inverse(ExplorerUser::posts)
}

class EntExplorerCodegenTest {

  private fun gen(
    generateEntExplorer: Boolean,
    normalizeWhitespace: Boolean = true,
  ): Map<String, String> {
    val user = ExplorerUser()
    val post = ExplorerPost()
    val all = listOf<EntSchema>(user, post)
    EntSchema.resolveEdges(all)
    return EntGenerator("com.example.ent", TEST_VIEWER_TYPE, generateEntExplorer = generateEntExplorer)
      .generateFileSpecs(all)
      .associate {
        val source = it.toString()
        it.name to if (normalizeWhitespace) source.replace("\\s+".toRegex(), " ") else source
      }
  }

  @Test
  fun `no explorer files are emitted unless the flag is on`() {
    val files = gen(generateEntExplorer = false)
    assertFalse("ExplorerUserExplorerEntity" in files.keys, files.keys.toString())
    assertFalse("GeneratedEntExplorerRegistry" in files.keys, files.keys.toString())
    val enabled = gen(generateEntExplorer = true)
    assertTrue("ExplorerUserExplorerEntity" in enabled.keys, enabled.keys.toString())
    assertTrue("GeneratedEntExplorerRegistry" in enabled.keys, enabled.keys.toString())
  }

  @Test
  fun `explorer files omit framework comments`() {
    val files = gen(generateEntExplorer = true, normalizeWhitespace = false)
    val commentStart = Regex("(?m)^\\s*(?://|/\\*)")
    val commentedFiles = files
      .filterKeys { it.endsWith("ExplorerEntity") || it == "GeneratedEntExplorerRegistry" }
      .filterValues(commentStart::containsMatchIn)
      .keys

    assertTrue(
      commentedFiles.isEmpty(),
      "Generated explorer files contain framework comments: $commentedFiles",
    )
  }

  @Test
  fun `adapter carries column metadata with sensitivity and filterability`() {
    val adapter = gen(generateEntExplorer = true).getValue("ExplorerUserExplorerEntity")
    assertTrue(
      """EntExplorerColumn(name = "secret", type = FieldType.STRING, nullable = false, unique = false, sensitive = true, filterable = false, orderable = false, entType = "String")""" in adapter,
      adapter,
    )
    assertTrue(
      """EntExplorerColumn(name = "name", type = FieldType.STRING, nullable = false, unique = false, sensitive = false, filterable = true, orderable = true, entType = "String")""" in adapter,
      adapter,
    )
  }

  @Test
  fun `sensitive fields are redacted in toRow and never materialized`() {
    val adapter = gen(generateEntExplorer = true).getValue("ExplorerUserExplorerEntity")
    assertTrue("""EntExplorerValue.redacted("secret")""" in adapter, adapter)
    assertFalse("entity.secret" in adapter, "sensitive property must never be read: $adapter")
  }

  @Test
  fun `enum columns validate against constant names`() {
    val adapter = gen(generateEntExplorer = true).getValue("ExplorerUserExplorerEntity")
    assertTrue(""""tier" to setOf("FREE", "PRO")""" in adapter, adapter)
    assertTrue("""entType = "Tier"""" in adapter, "enum ent type is the enum class: " + adapter)
    assertTrue("entity.tier.name" in adapter, adapter)
  }

  @Test
  fun `adapter extends the repository-backed base class and supplies the repository and id parser`() {
    val adapter = gen(generateEntExplorer = true).getValue("ExplorerUserExplorerEntity")
    assertTrue(
      "public object ExplorerUserExplorerEntity : RepositoryEntExplorerEntity<" in adapter,
      adapter,
    )
    assertTrue("= client.explorerUsers" in adapter, adapter)
    assertTrue("override fun parseId(id: String)" in adapter, adapter)
    assertTrue("override fun toRow(entity: ExplorerUser): EntExplorerRow" in adapter, adapter)
    // Listing and reading by id belong to the base class.
    assertFalse("override fun list(" in adapter, adapter)
    assertFalse("override fun `get`(" in adapter, adapter)
    assertFalse("client.driver" in adapter, "must not touch the raw driver: $adapter")
    assertFalse("DatabaseDriver.query" in adapter, "must not touch the raw driver: $adapter")
  }

  @Test
  fun `edges emit fk and filter link metadata by kind`() {
    val user = gen(generateEntExplorer = true).getValue("ExplorerUserExplorerEntity")
    assertTrue(
      """EntExplorerEdge(name = "posts", targetRouteName = "explorerPosts", cardinality = "to-many", localFkColumn = null, targetFilterColumn = "author_id")""" in user,
      user,
    )
    val post = gen(generateEntExplorer = true).getValue("ExplorerPostExplorerEntity")
    assertTrue(
      """EntExplorerEdge(name = "author", targetRouteName = "explorerUsers", cardinality = "to-one", localFkColumn = "author_id", targetFilterColumn = null)""" in post,
      post,
    )
  }

  @Test
  fun `generated entity list contains every adapter without a registry wrapper`() {
    val registry = gen(generateEntExplorer = true).getValue("GeneratedEntExplorerRegistry")
    assertTrue("val GeneratedEntExplorerRegistry: List<EntExplorerEntity<AppViewer, EntClient>>" in registry, registry)
    assertTrue("listOf(ExplorerUserExplorerEntity, ExplorerPostExplorerEntity)" in registry, registry)
    assertFalse("object GeneratedEntExplorerRegistry" in registry, registry)
    assertFalse("withViewerContext" in registry, registry)
    assertFalse("ViewerContext" in registry, registry)
  }
}
