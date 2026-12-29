package entkt.codegen

import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

/**
 * Pins the generated shape of the read-client files: `ReadOnlyEntClient` is
 * an interface carrying every read repository, one guarded internal
 * `ReadOnlyEntClientImpl` owns the runtime wiring,
 * and no public generated signature exposes the implementation type.
 *
 * The shared-context acceptance and no-writes surface are proved by the compile tests in
 * [ReadOnlyEntClientCompileTest], [ValidationReadClientCompileTest], and
 * [PrivacyReadClientCompileTest]; this test pins the emitted text so a
 * shape regression fails fast without a compiler invocation.
 */
class ReadClientGeneratorTest {

    private fun generateFiles(): List<com.squareup.kotlinpoet.FileSpec> {
        val car = Car()
        val user = User()
        EntSchema.resolveEdges(listOf(car, user))
        return EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generateFileSpecs(listOf(car, user))
    }

    private fun readClientOutput(): String =
        generateFiles().first { it.name == "ReadOnlyEntClient" }.toString()

    private fun readClientImplOutput(): String =
        generateFiles().first { it.name == "ReadOnlyEntClientImpl" }.toString()

    private fun carReadRepoOutput(): String =
        generateFiles().first { it.name == "CarReadRepo" }.toString()

    /** The read client, its implementation and every read repository. */
    private fun readClientFilesOutput(): String {
        val readClientFiles = generateFiles().filter { file ->
            file.name.startsWith("ReadOnlyEntClient") || file.name.endsWith("ReadRepo")
        }

        return readClientFiles.joinToString("\n") { file -> file.toString() }
    }

    private fun readRuntimeOutput(): String =
        generateFiles().first { it.name == "EntReadRuntime" }.toString()

    private fun carReadSurfaceOutput(): String =
        generateFiles().first { it.name == "CarReadSurface" }.toString()

    /** The generated findById member of one repository class. */
    private fun findByIdSpan(source: String): String {
        val start = source.indexOf("public fun findById")
        assert(start >= 0) { "findById not found in\n$source" }
        val closingBrace = "\n  }"
        val end = source.indexOf(closingBrace, start)
        check(end >= 0) { "findById tail not found in\n$source" }
        return source.substring(start, end + closingBrace.length)
    }

    @Test
    fun `rule repositories and index stages return their own query types`() {
        val files = generateFiles().associate { it.name to it.toString() }
        val repo = files.getValue("UserReadRepo")
        assertContains(repo, "fun query(block: UserQueryScope.() -> Unit = {}): UserReadQuery")
        assertContains(repo, "val indexes: UserReadIndexes")
        assertContains(repo, "val query = UserReadQuery(driver, runtime)")

        val query = files.getValue("UserReadQuery")
        assertContains(query, "EntityQueryBuilder<AppViewer, User, UserReadQuery>")
        assertContains(query, "configureQuery(UserQueryScope(driver, client, entityQuery), block)")
        assertContains(query, "fun queryCars(block: CarQueryScope.() -> Unit = {}): CarReadQuery")
        assertFalse(Regex("\\b(UserQuery|CarQuery)\\b").containsMatchIn(query), query)
        assertFalse("forUpdate" in query)
        // The longer return type makes KotlinPoet wrap the delegation, so compare without line breaks.
        val writableQuery = files.getValue("UserQuery").replace("\\s+".toRegex(), " ")
        assertContains(writableQuery, "fun forUpdate(): ForUpdateQuery<AppViewer, User>")
        assertContains(writableQuery, "ForUpdateQuery(entityQuery, readQueryExecutor)")

        val indexes = files.getValue("UserReadIndexes")
        assertContains(indexes, "fun query(block: UserQueryScope.() -> Unit = {}): UserReadQuery")
        assertContains(indexes, "UserReadQuery(driver, client).whereAllForInternalUse(predicates)")
        assertFalse(Regex("\\bUserQuery\\b").containsMatchIn(indexes), indexes)
        assertFalse("CarIndexes" in files || "CarReadIndexes" in files)
    }

    @Test
    fun `ReadOnlyEntClient implements the rule client marker and exposes every read repository`() {
        val output = readClientOutput()

        assert(output.contains("public interface ReadOnlyEntClient : EntRuleClient {")) {
            "ReadOnlyEntClient should extend the shared rule client marker\n$output"
        }
        assert(!Regex("\\bclass ReadOnlyEntClient\\b").containsMatchIn(output)) {
            "ReadOnlyEntClient must no longer be a class\n$output"
        }
        // Interface accessors carry no initializer.
        assert(output.contains("public val cars: CarReadRepo\n")) {
            "Interface should declare the cars read repo\n$output"
        }
        assert(output.contains("public val users: UserReadRepo\n")) {
            "Interface should declare the users read repo\n$output"
        }
    }

    @Test
    fun `posture-specific wrappers are absent`() {
        val output = readClientFilesOutput()

        assert(!output.contains("EntPrivacyReadClient"))
        assert(!output.contains("EntValidationReadClient"))
        assert(!Regex("\\bEntReadClient\\b").containsMatchIn(output))
        assert(!output.contains(" by delegate"))
    }

    @Test
    fun `one internal impl owns repository construction and the runtime contract`() {
        val output = readClientImplOutput()

        assert(output.contains("@EntktInternal\ninternal class ReadOnlyEntClientImpl(")) {
            "ReadOnlyEntClientImpl should be internal and marked @EntktInternal\n$output"
        }
        assert(output.contains(") : ReadOnlyEntClient,\n    EntReadRuntime {")) {
            "The impl should implement both ReadOnlyEntClient and EntReadRuntime\n$output"
        }
        assert(output.contains("override val cars: CarReadRepo = CarReadRepo(driver, carsHost)")) {
            "The impl should own repository construction\n$output"
        }
        // One shared repo type per entity — no posture-specific copies.
        val readClientFiles = readClientFilesOutput()
        val carRepos = Regex("public class \\w*CarReadRepo").findAll(readClientFiles).count()
        assert(
            carRepos == 1 &&
                !readClientFiles.contains("CarValidationReadRepo") &&
                !readClientFiles.contains("CarPrivacyReadRepo"),
        ) {
            "Exactly one shared CarReadRepo should exist\n$readClientFiles"
        }
    }

    @Test
    fun `read surface exposes correlated LOAD evaluation and read repo delegates it to its host`() {
        val readSurfaceOutput = carReadSurfaceOutput().replace("\\s+".toRegex(), " ")
        val readRepoOutput = carReadRepoOutput().replace("\\s+".toRegex(), " ")

        assert(
            readSurfaceOutput.contains(
                "public interface CarReadSurface { public fun evaluateLoadPrivacy(viewerContext: ViewerContext<AppViewer>, entities: List<Car>): PrivacyEvaluation<Car>",
            ),
        ) {
            "CarReadSurface should expose the correlated LOAD evaluation contract\n$readSurfaceOutput"
        }
        assert(
            readRepoOutput.contains(
                "override fun evaluateLoadPrivacy(viewerContext: ViewerContext<AppViewer>, entities: List<Car>): PrivacyEvaluation<Car> = host.evaluateLoadPrivacy(viewerContext, entities)",
            ),
        ) {
            "CarReadRepo should delegate the complete LOAD evaluation to its host surface\n$readRepoOutput"
        }
        assertFalse(readSurfaceOutput.contains("hasLoadPrivacy"))
        assertFalse(readRuntimeOutput().contains("hasLoadPrivacy"))
        assertFalse(readClientFilesOutput().contains("hasLoadPrivacy"))
    }

    @Test
    fun `read runtime dispatches recursive LOAD privacy by entity descriptor`() {
        val output = readRuntimeOutput().replace("\\s+".toRegex(), " ")

        assert(
            output.contains(
                "public interface EntReadRuntime : ReadQueryExecutionHost",
            ),
        ) {
            "the runtime host should provide explicit read guards and LOAD evaluation\n$output"
        }
        assert(!output.contains("public fun checkReadExecution()")) {
            "the generated runtime should inherit the reusable execution-host contract\n$output"
        }
        assert(!output.contains("currentViewerContext") && !output.contains("ViewerContextProvider"))
        assertFalse(output.contains("isConfigured"))
        assert(
            output.contains(
                "CarDescriptor -> this.cars.evaluateLoadPrivacy( " +
                    "viewerContext, entities as List<Car>, ) as PrivacyEvaluation<Entity>",
            ),
        ) {
            "recursive targets should retain the evaluator's correlated result\n$output"
        }
    }

    @Test
    fun `read repo keeps BY_ID delegation while the writable repo inherits it`() {
        val files = generateFiles()
        val carReadRepo = files.first { it.name == "CarReadRepo" }.toString()
        val carRepo = files.first { it.name == "CarRepo" }.toString()

        val readSpan = findByIdSpan(carReadRepo)
        assert(!carRepo.contains("fun findById(")) {
            "Writable repos should inherit the runtime implementation\n$carRepo"
        }

        // The read-only entry point contributes the id predicate and delegates
        // execution to the runtime query pipeline.
        assert(readSpan.contains("public fun findById(viewerContext: ViewerContext<AppViewer>, id: Int): ReadResult<Car?> {")) {
            "findById should retain its nullable ReadResult surface\n$readSpan"
        }
        assert(
            readSpan.contains("query.readOne(") &&
                readSpan.contains("operation = ReadOperation.BY_ID,"),
        ) {
            "findById should delegate BY_ID execution to ReadQueryExecutor\n$readSpan"
        }
        assert(
            readSpan.contains(
                "structuralPredicates = listOf(Predicate.Leaf<Car>(\"id\", Op.EQ, id))",
            ),
        ) {
            "findById should contribute the id predicate as framework-owned query structure\n$readSpan"
        }
        assert(!readSpan.contains("explain")) {
            "read repositories should not expose a query explain API\n$readSpan"
        }
    }

    @Test
    fun `no public signature exposes the impl type`() {
        val output = readClientFilesOutput()

        // The implementation type appears only in its own internal declaration.
        // Any additional occurrence means a generated signature started leaking it.
        val mentions = Regex("ReadOnlyEntClientImpl").findAll(output).count()
        assert(mentions == 1) {
            "ReadOnlyEntClientImpl should appear only in its declaration; found $mentions mentions\n$output"
        }
    }
}
