package entkt.codegen

import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

/**
 * Pins the generated shape of the read-client files: `ReadOnlyEntClient` is
 * an interface carrying every read repository, and each read repository is an
 * interface over the runtime's `EntityReadRepository`.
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

  /** The read client and every read repository. */
  private fun readClientFilesOutput(): String {
    val readClientFiles = generateFiles().filter { file ->
      file.name == "ReadOnlyEntClient" || file.name.endsWith("ReadRepo")
    }

    return readClientFiles.joinToString("\n") { file -> file.toString() }
  }

  private fun readRuntimeOutput(): String =
    generateFiles().first { it.name == "EntReadRuntime" }.toString()

  private fun carReadSurfaceOutput(): String =
    generateFiles().first { it.name == "CarReadSurface" }.toString()

  @Test
  fun `a read repository is an interface adding the query block and index helpers to the runtime's`() {
    val files = generateFiles().associate { it.name to it.toString().replace("\\s+".toRegex(), " ") }
    val userReadRepo = files.getValue("UserReadRepo")
    val carReadRepo = files.getValue("CarReadRepo")

    assertContains(
      userReadRepo,
      "public interface UserReadRepo : EntityReadRepository<AppViewer, User, UUID, UserQuery> {",
    )
    assertContains(userReadRepo, "public val indexes: UserIndexes")
    assertContains(userReadRepo, "public fun query(block: UserQueryScope.() -> Unit = {}): UserQuery")
    // Car has no eligible index, and findById comes from the runtime interface.
    assertFalse("indexes" in carReadRepo, carReadRepo)
    assertFalse("findById" in userReadRepo, userReadRepo)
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
  fun `read surface exposes correlated LOAD evaluation`() {
    val readSurfaceOutput = carReadSurfaceOutput().replace("\\s+".toRegex(), " ")

    assert(
      readSurfaceOutput.contains(
        "public interface CarReadSurface { public fun evaluateLoadPrivacy(viewerContext: ViewerContext<AppViewer>, entities: List<Car>): PrivacyEvaluation<Car>",
      ),
    ) {
      "CarReadSurface should expose the correlated LOAD evaluation contract\n$readSurfaceOutput"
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
}
