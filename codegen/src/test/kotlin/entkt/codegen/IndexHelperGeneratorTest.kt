package entkt.codegen

import entkt.codegen.client.RepoGenerator
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.IndexGenerationSpec
import entkt.codegen.query.IndexHelperGenerator
import entkt.codegen.query.QuerySurface
import entkt.codegen.validation.SchemaValidationResult
import entkt.postgres.vector.VectorMetric
import entkt.postgres.vector.hnsw
import entkt.postgres.vector.postgresVector
import entkt.postgres.vector.postgresVectorIndex
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Collapse generated whitespace so single-line substring matching works. */
private fun String.flat(): String = replace("\\s+".toRegex(), " ")

/** The body of one nested stage class, from its declaration to the next class declaration. */
private fun classBody(flat: String, name: String): String {
  val start = flat.indexOf("class $name internal")
  require(start >= 0) { "class $name not found in:\n$flat" }
  val next = flat.indexOf("class ", start + "class ".length)
  return if (next >= 0) flat.substring(start, next) else flat.substring(start)
}

private fun countOccurrences(haystack: String, needle: String): Int =
  haystack.split(needle).size - 1

private class IdxAuthor : EntSchema("authors", clientName = "idxAuthors") {
  override val id = EntId.long()
  val name by string("name")
}

private class IdxPost : EntSchema("posts", clientName = "idxPosts") {
  override val id = EntId.long()
  val title by string("title")
  val createdAt by instant("created_at")
  val sequence by long("sequence")
  val status by string("status")
  val author by belongsTo<IdxAuthor>("author_id")

  val byAuthorCreated = index("idx_posts_author_created", author.fk, createdAt)
  val byAuthorCreatedSeq = index("idx_posts_author_created_seq", author.fk, createdAt, sequence)
  val byAuthorStatus = index("idx_posts_author_status", author.fk, status)
}

private fun postOutput(): String {
  val post = IdxPost()
  val author = IdxAuthor()
  EntSchema.resolveEdges(listOf(post, author))
  return IndexHelperGenerator("com.example.ent", TEST_VIEWER)
    .generateFileSpec(EntityGenerationSpec.from(post))!!
    .toString().flat()
}

private class IdxEmailUser : EntSchema("users", clientName = "idxEmailUsers") {
  override val id = EntId.long()
  val email by string("email").uniqueIndex()
}

private class IdxNullableUnique : EntSchema("nuniq", clientName = "idxNullableUniques") {
  override val id = EntId.long()
  val nickname by string("nickname").nullable().uniqueIndex()
}

private class IdxNullable : EntSchema("nul", clientName = "idxNullables") {
  override val id = EntId.long()
  val nickname by string("nickname").nullable()
  val byNick = index("idx_nul_nickname", nickname)
}

private class IdxFriendship : EntSchema("friendships", clientName = "idxFriendships") {
  override val id = EntId.long()
  val requesterId by long("requester_id")
  val recipientId by long("recipient_id")
  val byPair = index("idx_friend_pair", requesterId, recipientId).unique()
}

private class IdxFlags : EntSchema("flags", clientName = "idxFlagses") {
  override val id = EntId.long()
  val active by bool("active")
  val byActive = index("idx_flags_active", active)
}

private class IdxUuidField : EntSchema("receipts", clientName = "idxUuidFields") {
  override val id = EntId.long()
  val externalId by uuid("external_id")
  val byExternalId = index("idx_receipts_external_id", externalId)
}

private class IdxBytes : EntSchema("blobs", clientName = "idxByteses") {
  override val id = EntId.long()
  val data by bytes("data")
  val byData = index("idx_blob_data", data)
}

private class IdxVec : EntSchema("vecs", clientName = "idxVecs") {
  override val id = EntId.long()
  val embedding by postgresVector("embedding", dimensions = 8).nullable()
  val byEmb = postgresVectorIndex("idx_vec_emb_hnsw", embedding).hnsw(VectorMetric.Cosine)
}

private class IdxPlainVec : EntSchema("pvecs", clientName = "idxPlainVecs") {
  override val id = EntId.long()
  val embedding by postgresVector("embedding", dimensions = 8).nullable()
  val byEmb = index("idx_pvec_emb", embedding)
}

private class IdxPartial : EntSchema("part", clientName = "idxPartials") {
  override val id = EntId.long()
  val email by string("email")
  val byEmailLive = index("idx_part_email_live", email).where("deleted_at IS NULL")
}

private class IdxFbAuthor : EntSchema("fbauthors", clientName = "idxFbAuthors") {
  override val id = EntId.long()
  val name by string("name")
}

private class IdxFbPost : EntSchema("fbposts", clientName = "idxFbPosts") {
  override val id = EntId.long()
  val writer by long("author_id")
  val author by belongsTo<IdxFbAuthor>("author_id").field(writer)
  val byWriter = index("idx_fbposts_writer", writer)
}

private class IdxNoIndex : EntSchema("plain", clientName = "idxNoIndexes") {
  override val id = EntId.long()
  val name by string("name")
}

private class IdxRangeNameCollision : EntSchema("rnc", clientName = "idxRangeNameCollisions") {
  override val id = EntId.long()
  val authorId by long("author_id")
  val createdAt by instant("created_at")
  val createdAtRange by instant("created_at_range")
  val i1 = index("idx_rnc_created", authorId, createdAt)
  val i2 = index("idx_rnc_created_range", authorId, createdAtRange)
}

private class IdxValueColumn : EntSchema("vc", clientName = "idxValueColumns") {
  override val id = EntId.long()
  val value by long("value_col")
  val i = index("idx_vc", value)
}

private class IdxNullableComposite : EntSchema("ncomp", clientName = "idxNullableComposites") {
  override val id = EntId.long()
  val tenantId by long("tenant_id").nullable()
  val name by string("name")
  val byTenantName = index("idx_ncomp_tenant_name", tenantId, name)
}

class IndexHelperGeneratorTest {

  private val gen = IndexHelperGenerator("com.example.ent", TEST_VIEWER)
  private val repo = RepoGenerator("com.example.ent", TEST_VIEWER)

  private class Problem : EntSchema("problems", clientName = "problems") {
    override val id = EntId.long()
  }

  private class TestCase : EntSchema("test_cases", clientName = "testCases") {
    override val id = EntId.long()
    val problem by belongsTo<Problem>("problem_id")
    val position by int("sort_position")
    val label by string("label")
    val byProblemAndPosition by index("uq_problem_position", problem.fk, position).unique()
    val byProblemAndLabel by index("idx_problem_label", problem.fk, label)
    val byLabel = index("idx_label", label)
  }

  private fun output(schema: EntSchema): String {
    EntSchema.resolveEdges(listOf(schema))
    return IndexHelperGenerator("com.example.ent", TEST_VIEWER)
      .generateFileSpec(EntityGenerationSpec.from(schema))!!
      .toString()
      .replace("\\s+".toRegex(), " ")
  }

  @Test
  fun `repo with eligible indexes exposes an indexes namespace`() {
    val post = IdxPost(); val author = IdxAuthor()
    EntSchema.resolveEdges(listOf(post, author))
    val repoOut = repo.generateFileSpec(EntityGenerationSpec.from(post)).toString().flat()
    assertTrue("val indexes: IdxPostIndexes" in repoOut, repoOut)
    assertTrue("IdxPostIndexes(driver, client)" in repoOut, repoOut)
  }

  @Test
  fun `repo without eligible indexes has no indexes namespace and no file`() {
    val s = IdxNoIndex(); EntSchema.resolveEdges(listOf(s))
    val repoOut = repo.generateFileSpec(EntityGenerationSpec.from(s)).toString()
    assertTrue("public val indexes:" !in repoOut, repoOut)
    assertNull(gen.generateFileSpec(EntityGenerationSpec.from(s)), "no eligible index → no Indexes file")
  }

  @Test
  fun `generates the indexes namespace class and delegates to the query builder`() {
    val out = postOutput()
    assertTrue("public class IdxPostIndexes internal constructor(" in out, out)
    assertTrue("val q = IdxPostQuery(driver, client)" in out, out)
    assertTrue(".whereAllForInternalUse(predicates)" in out, out)
    assertTrue("driver.query" !in out, out)
    assertTrue("driver.count" !in out, out)
  }

  @Test
  fun `native non-btree (pgvector hnsw) indexes generate no helpers`() {
    val s = IdxVec(); EntSchema.resolveEdges(listOf(s))
    assertTrue(IndexGenerationSpec.allOf(s).isEmpty())
    assertNull(gen.generateFileSpec(EntityGenerationSpec.from(s)))
  }

  @Test
  fun `plain index over a native pgvector column generates no helpers`() {
    val s = IdxPlainVec(); EntSchema.resolveEdges(listOf(s))
    assertTrue(IndexGenerationSpec.allOf(s).isEmpty())
    assertNull(gen.generateFileSpec(EntityGenerationSpec.from(s)))
  }

  @Test
  fun `bytes column generates no equality helper stage`() {
    val s = IdxBytes(); EntSchema.resolveEdges(listOf(s))
    assertTrue(IndexGenerationSpec.allOf(s).isEmpty())
    assertNull(gen.generateFileSpec(EntityGenerationSpec.from(s)))
  }

  @Test
  fun `partial raw-SQL indexes are skipped`() {
    val s = IdxPartial(); EntSchema.resolveEdges(listOf(s))
    assertTrue(IndexGenerationSpec.allOf(s).isEmpty())
    assertNull(gen.generateFileSpec(EntityGenerationSpec.from(s)))
  }

  @Test
  fun `unique single-column index generates a find terminal delegating to firstOrNull`() {
    val s = IdxEmailUser(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    assertTrue("fun email(email: String)" in out, out)
    val email = classBody(out, "Email")
    assertTrue("fun find(viewerContext: ViewerContext<AppViewer>): ReadResult<IdxEmailUser?>" in email, email)
    assertTrue("return q.firstOrNull(viewerContext)" in email, email)
    assertTrue("fun query(" in email, email)
    for (legacy in listOf("fun orNull", "fun visibleOrNull", "fun orError", "fun orThrow")) {
      assertTrue(legacy !in email, email)
    }
  }

  @Test
  fun `unique composite generates find only at the full unique stage`() {
    val s = IdxFriendship(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    assertEquals(1, countOccurrences(out, "fun find(viewerContext: ViewerContext<AppViewer>)"), out)
    val prefix = classBody(out, "RequesterId")
    assertTrue("fun recipientId(recipientId: Long)" in prefix, prefix)
    assertTrue("fun query(" in prefix, prefix)
    assertTrue("fun find(" !in prefix, prefix)
    val full = classBody(out, "RequesterIdRecipientId")
    assertTrue("fun find(viewerContext: ViewerContext<AppViewer>): ReadResult<IdxFriendship?>" in full, full)
  }

  @Test
  fun `range-bound stages never expose unique terminals`() {
    val s = IdxFriendship(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    val rangeStage = classBody(out, "RequesterIdRecipientIdRange")
    assertTrue("fun query(" in rangeStage, rangeStage)
    assertTrue("fun find(" !in rangeStage, rangeStage)
  }

  @Test
  fun `composite indexes generate left-prefix staged helpers only`() {
    val out = postOutput()
    assertTrue("class AuthorId internal" in out, out)
    assertTrue("class AuthorIdCreatedAt internal" in out, out)
    assertTrue("class AuthorIdCreatedAtSequence internal" in out, out)
    assertTrue("class AuthorIdStatus internal" in out, out)
    assertTrue("class CreatedAt internal" !in out, out)
    assertTrue("class Sequence internal" !in out, out)
    assertTrue("class Status internal" !in out, out)
  }

  @Test
  fun `shared prefixes from multiple indexes merge into one staged prefix`() {
    val out = postOutput()
    assertEquals(1, countOccurrences(out, "class AuthorId internal"), out)
    val authorId = classBody(out, "AuthorId")
    assertTrue("fun createdAt(createdAt: Instant)" in authorId, authorId)
    assertTrue("fun status(status: String)" in authorId, authorId)
  }

  @Test
  fun `ordered next indexed columns generate range-block stages`() {
    val out = postOutput()
    assertTrue("fun createdAt(block: IndexRangeBuilder<IdxPost, Instant>" in out, out)
    assertTrue("fun sequence(block: IndexRangeBuilder<IdxPost, Long>" in out, out)
    assertTrue("fun status(block: IndexRangeBuilder<IdxPost, String>" in out, out)
    assertTrue("fun authorId(block: IndexRangeBuilder<IdxPost, Long>" in out, out)
  }

  @Test
  fun `equality and range overloads for the same column coexist`() {
    val out = postOutput()
    assertTrue("fun createdAt(createdAt: Instant)" in out, out)
    assertTrue("fun createdAt(block: IndexRangeBuilder<IdxPost, Instant>" in out, out)
  }

  @Test
  fun `a uuid field at the start of an index generates a range-block stage`() {
    val s = IdxUuidField(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    assertTrue("fun externalId(externalId: UUID)" in out, out)
    assertTrue("fun externalId(block: IndexRangeBuilder<IdxUuidField, UUID>" in out, out)
  }

  @Test
  fun `unordered indexed columns do not generate range-block stages`() {
    val s = IdxFlags(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    assertTrue("fun active(active: Boolean)" in out, out)
    assertTrue("fun active(block:" !in out, out)
  }

  @Test
  fun `range-block stage exposes query but no later indexed columns or terminals`() {
    val out = postOutput()
    val rangeStage = classBody(out, "AuthorIdCreatedAtRange")
    assertTrue("fun query(" in rangeStage, rangeStage)
    assertTrue("fun sequence(" !in rangeStage, rangeStage)
    assertTrue("fun find(" !in rangeStage, rangeStage)
  }

  @Test
  fun `helper names use generated column-ref property names not storage names`() {
    val out = postOutput()
    assertTrue("fun authorId(" in out, out)
    assertTrue("fun createdAt(" in out, out)
    assertTrue("author_id" !in out, out)
    assertTrue("created_at" !in out, out)
  }

  @Test
  fun `field-backed FK uses the captured declaration name`() {
    val post = IdxFbPost(); val author = IdxFbAuthor()
    EntSchema.resolveEdges(listOf(post, author))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(post))!!.toString().flat()
    assertTrue("fun writer(writer: Long)" in out, out)
    assertTrue("authorId" !in out, out)
  }

  @Test
  fun `nullable non-unique index generates a non-null helper parameter`() {
    val s = IdxNullable(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    assertTrue("fun nickname(nickname: String)" in out, out)
    assertTrue("nickname: String?" !in out, out)
  }

  @Test
  fun `nullable composite prefix generates non-null helper parameters`() {
    val s = IdxNullableComposite(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    assertTrue("fun tenantId(tenantId: Long)" in out, out)
    assertTrue("fun name(name: String)" in out, out)
    assertTrue("Long?" !in out, out)
    assertTrue("String?" !in out, out)
  }

  @Test
  fun `nullable unique index does not generate a find terminal in V1`() {
    val s = IdxNullableUnique(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    assertTrue("fun nickname(nickname: String)" in out, out)
    assertEquals(0, countOccurrences(out, "fun find()"), out)
    assertTrue("fun query(" in out, out)
  }

  @Test
  fun `reserved-name column uses a suffixed value parameter in code and printed paths`() {
    val s = IdxValueColumn(); EntSchema.resolveEdges(listOf(s))
    val out = gen.generateFileSpec(EntityGenerationSpec.from(s))!!.toString().flat()
    // `value` is a soft keyword, so the method name is backtick-escaped,
    // but the value parameter is suffixed rather than escaped.
    assertTrue("fun `value`(valueValue: Long)" in out, out)
    assertEquals(
      listOf("indexes.value(valueValue).query()"),
      IndexGenerationSpec.allOf(s).single { index -> index.name == "idx_vc" }.buildHelperPaths(),
    )
  }

  @Test
  fun `schema validation reports index-helper collisions (explain stays consistent with codegen)`() {
    // SchemaInspector.validate (and therefore explain, which validates
    // first) must surface the same collision codegen rejects, rather
    // than advertising helper paths for an invalid surface.
    val result = SchemaInspector.validate(listOf(IdxRangeNameCollision()))
    assertIs<SchemaValidationResult.Invalid>(result, "expected validation to fail")
    assertTrue(result.reasons.any { it.contains("collision") }, result.reasons.toString())

    assertFailsWith<IllegalStateException> {
      SchemaInspector.explain(listOf(IdxRangeNameCollision()))
    }
  }

  @Test
  fun `query and query block delegate the seeded prefix to the query builder`() {
    val out = postOutput()
    val authorId = classBody(out, "AuthorId")
    assertTrue("fun query(block: IdxPostQueryScope.() -> Unit" in authorId, authorId)
    assertTrue(".apply(block)" in authorId, authorId)
  }

  @Test
  fun `schema printer advertises generated helper paths`() {
    val post = IdxPost(); val author = IdxAuthor()
    EntSchema.resolveEdges(listOf(post, author))
    val created = IndexGenerationSpec.allOf(post)
      .single { index -> index.name == "idx_posts_author_created" }
      .buildHelperPaths()
    assertEquals(
      listOf(
        "indexes.authorId(authorId).query()",
        "indexes.authorId(authorId).createdAt(createdAt).query()",
      ),
      created,
    )
  }

  @Test
  fun `named FK composite helpers return existing full-key stages on both read surfaces`() {
    val problem = Problem()
    val testCase = TestCase()
    EntSchema.resolveEdges(listOf(problem, testCase))
    for (surface in QuerySurface.entries) {
      val out = IndexHelperGenerator("com.example.ent", TEST_VIEWER, surface)
        .generateFileSpec(EntityGenerationSpec.from(testCase))!!.toString().replace("\\s+".toRegex(), " ")
      assertContains(out, "fun byProblemAndPosition(problemId: Long, position: Int): ProblemIdPosition")
      assertContains(out, "= this.problemId(problemId).position(position)")
      assertContains(out, "fun byProblemAndLabel(problemId: Long, label: String): ProblemIdLabel")
      assertContains(out, "= this.problemId(problemId).label(label)")
      assertContains(out, "fun problemId(problemId: Long)")
      assertContains(out, "fun position(position: Int)")
      assertContains(out, "fun find(viewerContext: ViewerContext<AppViewer>): ReadResult<TestCase?>")
      assertFalse("fun byLabel(" in out, out)
      assertFalse("driver.query" in out, out)
      assertEquals(1, out.split("class ProblemId internal").size - 1, out)
    }
    assertContains(
      IndexGenerationSpec.allOf(testCase)
        .single { index -> index.name == "uq_problem_position" }
        .buildHelperPaths(),
      "indexes.byProblemAndPosition(problemId = problemId, position = position).query()",
    )
  }

  @Test
  fun `nullable unique and nonunique named helpers keep the existing query-only surface`() {
    class Record : EntSchema("records", clientName = "records") {
      override val id = EntId.long()
      val nickname by string("nickname").nullable()
      val status by string("status")
      val byNickname by index("uq_nickname", nickname).unique()
      val byStatus by index("idx_status", status)
    }
    val out = output(Record())
    assertContains(out, "fun byNickname(nickname: String): Nickname")
    assertContains(out, "fun byStatus(status: String): Status")
    assertContains(out, "fun query(")
    assertFalse("fun find(" in out, out)
  }

  @Test
  fun `field-backed FK accessor arguments use the field declaration name`() {
    class Record : EntSchema("records", clientName = "records") {
      override val id = EntId.long()
      val writer by long("problem_ref")
      val problem by belongsTo<Problem>("problem_ref").field(writer)
      val byWriter by index("idx_problem_ref", problem.fk)
    }
    val record = Record()
    val problem = Problem()
    EntSchema.resolveEdges(listOf(record, problem))
    val out = IndexHelperGenerator("com.example.ent", TEST_VIEWER)
      .generateFileSpec(EntityGenerationSpec.from(record))!!.toString()
    assertContains(out, "fun byWriter(writer: Long): Writer")
    assertContains(out, "= this.writer(writer)")
  }

  @Test
  fun `named accessor arguments need no stage-local name suffixes`() {
    class Record : EntSchema("records", clientName = "records") {
      override val id = EntId.long()
      val driver by long("driver_col")
      val driverValue by long("driver_value_col")
      val byDrivers by index("idx_drivers", driver, driverValue)
    }
    val out = output(Record())
    assertContains(out, "fun byDrivers(driver: Long, driverValue: Long): DriverDriverValue")
    assertContains(out, "= this.driver(driver).driverValue(driverValue)")
  }
}
