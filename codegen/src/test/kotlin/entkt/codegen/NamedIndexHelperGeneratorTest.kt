package entkt.codegen

import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.IndexGenerationSpec
import entkt.codegen.query.IndexHelperGenerator
import entkt.codegen.query.QuerySurface
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class NamedIndexHelperGeneratorTest {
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
