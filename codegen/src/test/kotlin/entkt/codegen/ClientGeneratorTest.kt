package entkt.codegen

import com.squareup.kotlinpoet.FileSpec
import entkt.codegen.client.ClientGenerator
import entkt.codegen.client.EntClientConfigGenerator
import entkt.codegen.client.EntClientHooksGenerator
import entkt.codegen.client.EntClientInterceptorsGenerator
import entkt.codegen.client.EntClientPoliciesGenerator
import entkt.codegen.client.EntTransactionClientGenerator
import entkt.codegen.client.ReadWriteEntClientGenerator
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals

class ClientGeneratorTest {

  private fun buildSchemas(): List<EntSchema> {
    val car = Car()
    val user = User()
    EntSchema.resolveEdges(listOf(car, user))
    return listOf(
      car,
      user,
    )
  }

  /** The seven client files, in the order EntGenerator emits them. */
  private fun generateClientFileSpecs(schemas: List<EntSchema>): List<FileSpec> {
    val entitySpecs = schemas.map { schema -> EntityGenerationSpec.from(schema) }
    val entitySpecsInDependencyOrder = EntityGenerationSpec.sortByDependencies(entitySpecs)

    return listOf(
      EntClientHooksGenerator("com.example.ent").generateFileSpec(entitySpecs),
      EntClientPoliciesGenerator("com.example.ent", TEST_VIEWER).generateFileSpec(entitySpecs),
      EntClientInterceptorsGenerator("com.example.ent", TEST_VIEWER).generateFileSpec(entitySpecs),
      EntClientConfigGenerator("com.example.ent").generateFileSpec(),
      ReadWriteEntClientGenerator("com.example.ent").generateFileSpec(entitySpecsInDependencyOrder),
      EntTransactionClientGenerator("com.example.ent").generateFileSpec(),
      ClientGenerator("com.example.ent", TEST_VIEWER).generateFileSpec(entitySpecsInDependencyOrder),
    )
  }

  @Test
  fun `generates EntClient class`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(output.contains("class EntClient")) { "Should generate EntClient\n$output" }
    assert(output.contains("class EntTransactionClient")) {
      "Should generate the transaction-scoped facade\n$output"
    }
    assert(output.contains("interface ReadWriteEntClient")) {
      "Should generate the shared repository capability\n$output"
    }
  }

  @Test
  fun `root and transaction clients share the read-write client interface`() {
    val output = generateClientFileSpecs(buildSchemas()).toString().replace("\\s+".toRegex(), " ")

    val interfaceStart = output.indexOf("interface ReadWriteEntClient")
    val interfaceEnd = output.indexOf("class EntTransactionClient", interfaceStart)
    val readWriteClient = output.substring(interfaceStart, interfaceEnd)
    assert(readWriteClient.contains("val cars: CarRepo") && readWriteClient.contains("val users: UserRepo") &&
      !readWriteClient.contains("ViewerContext")) {
      "ReadWriteEntClient should expose repositories without ambient viewer state\n$output"
    }
    assert(output.contains("class EntTransactionClient") && output.contains(": ReadWriteEntClient by client")) {
      "EntTransactionClient should delegate ReadWriteEntClient\n$output"
    }
  }

  @Test
  fun `EntClient batch-registers the whole schema set before building repos`() {
    val output = generateClientFileSpecs(buildSchemas()).toString()

    // Drivers that materialize storage need the complete set at
    // once: foreign keys between mutually-referencing entities have
    // no valid one-schema-at-a-time creation order.
    assert(output.contains("driver.also { it.registerAll(SCHEMAS) }")) {
      "driver property should batch-register the schema set\n$output"
    }

    // Ordering is the load-bearing part. Each repo registers its own
    // schema from its property initializer, and property initializers
    // run in declaration order — so the batch call has to live on the
    // `driver` property declared before every repository.
    val clientStart = output.indexOf("public class EntClient private constructor(")
    val driverProp = output.indexOf("registerAll(SCHEMAS)", clientStart)
    val firstRepo = output.indexOf("override val cars:", clientStart)
    assert(driverProp in 0 until firstRepo) {
      "registerAll must be wired before the first repo property\n$output"
    }
  }

  @Test
  fun `EntClient takes a DatabaseDriver and optional config in its constructor`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(output.contains("import entkt.runtime.driver.DatabaseDriver")) { "Should import DatabaseDriver\n$output" }
    assert(output.contains("driver: DatabaseDriver")) { "Should take DatabaseDriver in constructor\n$output" }
    assert(output.contains("config: EntClientConfig.() -> Unit = {}")) {
      "Should take optional config lambda\n$output"
    }
  }

  @Test
  fun `EntClient and config carry defaultRelationshipLocking defaulting to OwnerOnly`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString().replace("\\s+".toRegex(), " ")

    // The public config owns the default; the client reads its resolved value.
    val decls = Regex("defaultRelationshipLocking: RelationshipLocking = RelationshipLocking\\.OwnerOnly")
      .findAll(output).count()
    assert(decls == 1) {
      "Expected the config to declare defaultRelationshipLocking = OwnerOnly; found $decls\n$output"
    }
    assert(
      output.contains(
        "defaultRelationshipLocking: RelationshipLocking = configuration.defaultRelationshipLocking",
      ),
    ) {
      "The client must initialize its default from configuration\n$output"
    }
    // Transaction clients reuse the client's copied configuration.
    assert(output.contains("EntClient(txDriver, configuration, txBinding)")) {
      "withTransaction must reuse the client's configuration\n$output"
    }
    assert(!output.contains("tx.defaultRelationshipLocking ="))
    assert(!output.contains("scoped.defaultRelationshipLocking"))
  }

  @Test
  fun `EntClient exposes a repo property per schema`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString().replace("\\s+".toRegex(), " ")

    assert(output.contains("val cars: CarRepo = CarRepo( driver = driver, client = this,")) {
      "Should expose cars: CarRepo\n$output"
    }
    assert(output.contains("val users: UserRepo = UserRepo( driver = driver, client = this,")) {
      "Should expose users: UserRepo\n$output"
    }
  }

  @Test
  fun `EntClient copies configuration before constructing complete repos`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString().replace("\\s+".toRegex(), " ")

    assert(output.contains("EntClientConfig().apply(config).deepCopy()")) {
      "The public constructor should copy its configuration once\n$output"
    }
    assert(output.contains("private val configuration: EntClientConfig,")) {
      "The client should hold the copied configuration itself\n$output"
    }
    assert(output.contains("configuredHooks = configuration.hooksConfig.cars")) {
      "The cars repo should receive configured hooks in its constructor\n$output"
    }
    assert(output.contains("configuredPrivacy = configuration.policiesConfig.usersPrivacyConfig")) {
      "The users repo should receive privacy configuration in its constructor\n$output"
    }
    assert(output.contains("configuredValidation = configuration.policiesConfig.usersValidationConfig")) {
      "The users repo should receive validation configuration in its constructor\n$output"
    }
    assert(!output.contains("attachClientForInternalUse") && !output.contains(".applyHooks("))
  }

  @Test
  fun `EntClient dispatches LOAD privacy by entity descriptor`() {
    val output = generateClientFileSpecs(buildSchemas()).toString().replace("\\s+".toRegex(), " ")

    assert(
      output.contains(
        "@EntktInternal @Suppress(\"UNCHECKED_CAST\") override fun <Entity : EntEntity<*>> evaluate(",
      ),
    ) { output }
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
  fun `EntClient is itself the read-only client that rules are given`() {
    val output = generateClientFileSpecs(buildSchemas()).toString().replace("\\s+".toRegex(), " ")

    assert(output.contains(": ReadQueryExecutionHost<AppViewer>, ReadWriteEntClient {")) { output }
    assert(output.contains("public interface ReadWriteEntClient : ReadOnlyEntClient {")) { output }
    assert(!output.contains("readOnlyClient") && !output.contains("ReadOnlyEntClientImpl")) { output }
    assert(!output.contains("CreateMutationOperation"))
    assert(!output.contains("DeleteMutationOperation"))
    assert(!output.contains("UpdateMutationOperation"))
    assert(!output.contains("createMutations"))
    assert(!output.contains("deleteMutations"))
    assert(!output.contains("updateMutations"))
    assert(!output.contains("privacyReadClient") && !output.contains("validationReadClient"))
    assert(!output.contains("privacyRuleClient(") && !output.contains("validationRuleClient("))
    assert(!output.contains("evaluateCreatePrivacy") && !output.contains("evaluateCreateValidation")) {
      "The mutation executors should consume typed rule phases directly\n$output"
    }
  }

  @Test
  fun `EntClientConfig copies every nested configuration and setting`() {
    val output = generateClientFileSpecs(buildSchemas()).toString().replace("\\s+".toRegex(), " ")

    assert(output.contains("internal fun deepCopy(): EntClientConfig = EntClientConfig(this)"))
    assert(output.contains("transactionRequirement = source.transactionRequirement"))
    assert(output.contains("defaultUpdateConsistency = source.defaultUpdateConsistency"))
    assert(output.contains("defaultRelationshipLocking = source.defaultRelationshipLocking"))
    assert(!output.contains("ResolvedEntClientConfig") && !output.contains("resolveForInternalUse"))
    assert(output.contains("hooksConfig = source.hooksConfig.deepCopy()"))
    assert(output.contains("cars = source.cars.deepCopy()"))
    assert(output.contains("internal fun deepCopy(): EntClientHooks = EntClientHooks(this)"))
    assert(!output.contains("ResolvedEntClientHooks"))
    assert(output.contains("policiesConfig = source.policiesConfig.deepCopy()"))
    assert(output.contains("usersPrivacyConfig = source.usersPrivacyConfig.deepCopy()"))
    assert(output.contains("usersValidationConfig = source.usersValidationConfig.deepCopy()"))
    assert(output.contains("internal fun deepCopy(): EntClientPolicies = EntClientPolicies(this)"))
    assert(!output.contains("ResolvedEntClientPolicies"))
    assert(output.contains("interceptorsConfig = source.interceptorsConfig.deepCopy()"))
    assert(output.contains("config = source.config.deepCopy()"))
    assert(output.contains("internal fun deepCopy(): EntClientInterceptors = EntClientInterceptors(this)"))
    assert(!output.contains("ResolvedEntInterceptorsConfig"))
    assert(!output.contains("snapshotForInternalUse") && !output.contains("copyFromForInternalUse"))
  }

  @Test
  fun `EntClient is emitted in the configured package`() {
    val schemas = buildSchemas()
    val file = generateClientFileSpecs(schemas).single { it.name == "EntClient" }

    assertEquals("com.example.ent", file.packageName)
    assertEquals("EntClient", file.name)
  }

  @Test
  fun `emits every top-level client class in a separate same-named file`() {
    val files = generateClientFileSpecs(buildSchemas())

    assertEquals(
      setOf(
        "EntClientHooks",
        "EntClientPolicies",
        "EntClientInterceptors",
        "EntClientConfig",
        "ReadWriteEntClient",
        "EntTransactionClient",
        "EntClient",
      ),
      files.map { it.name }.toSet(),
    )
    assert(!files.single { it.name == "EntClient" }.toString().contains("class CarHooks"))
  }

  @Test
  fun `EntClient runs withTransaction through its transaction binding`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString().replace("\\s+".toRegex(), " ")

    assert(
      output.contains(
        "public fun <T> withTransaction(isolation: IsolationLevel? = null, " +
          "block: TransactionScope.(EntTransactionClient) -> T): " +
          "TransactionResult<T> {"
      )
    ) {
      "withTransaction should return TransactionResult<T>\n$output"
    }
    assert(output.contains("EntTransactionClient(EntClient(txDriver, configuration, txBinding))")) {
      "the transaction's client should get the client's configuration and the transaction's binding, " +
        "and be exposed only through the facade\n$output"
    }
    assert(
      output.contains(
        "return transactionBinding.runTransaction(driver, isolation, buildTransactionClient, block)"
      )
    ) {
      "withTransaction should forward isolation unchanged and run through the binding\n$output"
    }
    assert(output.contains("override fun checkReadExecution() { transactionBinding.checkClientOperation() }")) {
      "reads should reject captured-root operations\n$output"
    }

    // No throwing/OrError transaction variant survives, and the
    // visible-scan overfetch cap is gone with the visible* family.
    assert(!output.contains("withTransactionOrError")) {
      "withTransactionOrError should be removed — getOrThrow() is the only throwing projection\n$output"
    }
    assert(!output.contains("visibleOverfetchLimit")) {
      "visibleOverfetchLimit should be gone from the client and config\n$output"
    }
  }

  @Test
  fun `EntTransactionClient exposes repos but no context scoping or nested transaction entry point`() {
    val output = generateClientFileSpecs(buildSchemas()).toString().replace("\\s+".toRegex(), " ")
    val start = output.indexOf("class EntTransactionClient")
    val end = output.indexOf("class EntClient private constructor(", start)
    assert(start >= 0 && end > start) { "Could not isolate EntTransactionClient\n$output" }
    val transactionClient = output.substring(start, end)

    assert(transactionClient.contains(": ReadWriteEntClient by client")) {
      "Transaction facade should delegate the repository capability\n$transactionClient"
    }
    assert(!transactionClient.contains("override val cars:"))
    assert(!transactionClient.contains("withViewerContext"))
    assert(!transactionClient.contains("bypassPrivacy_DANGEROUS"))
    assert(!transactionClient.contains("fun <T> withTransaction(")) {
      "Nested transactions must be absent from the transaction facade\n$transactionClient"
    }
    assert(transactionClient.contains("client: EntClient") &&
      !transactionClient.contains("val client: EntClient")) {
      "The delegated EntClient must remain a constructor parameter, not an exposed property\n$transactionClient"
    }
  }

  @Test
  fun `withTransaction reuses the client's repository configuration`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(output.contains("EntClient(txDriver, configuration, txBinding)")) {
      "Transactional repositories should be constructed from the client's configuration\n$output"
    }
    assert(!output.contains("copyHooksFrom"))
  }

  @Test
  fun `uses the generic runtime entity hooks holder`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(output.contains("EntityHooks<CarBeforeSaveState, CarBeforeCreateState, CarBeforeUpdateState, Car>"))
    assert(output.contains("EntityHooks<UserBeforeSaveState, UserBeforeCreateState, UserBeforeUpdateState, User>"))
    assert(!output.contains("class CarHooks") && !output.contains("class UserHooks"))
    assert(!output.contains("ResolvedEntityHooks"))
    assert(!output.contains("beforeCreateHooks") && !output.contains("beforeCreateBatchHook"))
  }

  @Test
  fun `generates EntClientHooks with per-entity methods`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString().replace("\\s+".toRegex(), " ")

    assert(output.contains("class EntClientHooks")) {
      "Should generate EntClientHooks\n$output"
    }
    assert(output.contains("fun cars(block: EntityHooks<CarBeforeSaveState, CarBeforeCreateState, CarBeforeUpdateState, Car>.() -> Unit)")) {
      "Should have cars method on EntClientHooks\n$output"
    }
    assert(output.contains("fun users(block: EntityHooks<UserBeforeSaveState, UserBeforeCreateState, UserBeforeUpdateState, User>.() -> Unit)")) {
      "Should have users method on EntClientHooks\n$output"
    }
  }

  @Test
  fun `generates EntClientConfig with hooks method`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(output.contains("class EntClientConfig")) {
      "Should generate EntClientConfig\n$output"
    }
    assert(output.contains("fun hooks(block: EntClientHooks.() -> Unit)")) {
      "Should have hooks method on EntClientConfig\n$output"
    }
  }

  @Test
  fun `hooks DSL classes are annotated with EntktDsl`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    val hooksPos = output.indexOf("class EntClientHooks")
    val entktDslBeforeHooks = output.lastIndexOf("@EntktDsl", hooksPos)
    assert(entktDslBeforeHooks != -1 && entktDslBeforeHooks < hooksPos) {
      "EntClientHooks should be annotated with @EntktDsl\n$output"
    }
  }

  @Test
  fun `generates EntClientPolicies with per-entity registration`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(output.contains("class EntClientPolicies")) {
      "Should generate EntClientPolicies\n$output"
    }
    assert(output.contains("fun cars(policy: EntityPolicy<Car, CarPolicyScope>)")) {
      "Should have cars policy registration method\n$output"
    }
    assert(output.contains("fun users(policy: EntityPolicy<User, UserPolicyScope>)")) {
      "Should have users policy registration method\n$output"
    }
  }

  @Test
  fun `EntClientConfig has policies method`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(output.contains("fun policies(block: EntClientPolicies.() -> Unit)")) {
      "Should have policies method on EntClientConfig\n$output"
    }
  }

  @Test
  fun `EntClientConfig has no ambient viewer context method`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(!output.contains("ViewerContextProvider"))
    assert(!output.contains("viewerContextProvider"))
    assert(!output.contains("fun viewerContext("))
  }

  @Test
  fun `EntClient has no context-scoping methods`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(!output.contains("withViewerContext"))
    assert(!output.contains("bypassPrivacy_DANGEROUS"))
    assert(!output.contains("currentViewerContext"))
  }

  @Test
  fun `EntClient has no read-client adapters`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(!output.contains("EntPrivacyReadClient"))
    assert(!output.contains("EntValidationReadClient"))
    assert(!output.contains("asValidationReadClientForInternalUse"))
    assert(!output.contains("asPrivacyReadClientForInternalUse"))
    assert(!output.contains("asReadClientForInternalUse")) {
      "The arbitrary-context asReadClientForInternalUse adapter should be removed\n$output"
    }
    // The full-client fixed-context clone is dead once evaluators use
    // the adapters — removed, not kept around.
    assert(!output.contains("withFixedViewerContextForInternalUse")) {
      "The fixed-context full-client clone should be removed\n$output"
    }
  }

  @Test
  fun `withTransaction reuses policy configuration without copying viewer state`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(!output.contains("viewerContextProvider"))
    assert(output.contains("EntClient(txDriver, configuration, txBinding)")) {
      "withTransaction should rebuild repos from the resolved policy configuration\n$output"
    }
    assert(!output.contains("copyPrivacyFrom") && !output.contains("copyValidationFrom"))
  }

  @Test
  fun `repo constructors receive policies from config`() {
    val schemas = buildSchemas()
    val output = generateClientFileSpecs(schemas).toString()

    assert(output.contains("configuredPrivacy = configuration.policiesConfig.carsPrivacyConfig"))
    assert(output.contains("configuredPrivacy = configuration.policiesConfig.usersPrivacyConfig"))
    assert(output.contains("configuredValidation = configuration.policiesConfig.carsValidationConfig"))
    assert(output.contains("configuredValidation = configuration.policiesConfig.usersValidationConfig"))
    assert(!output.contains("applyPrivacy") && !output.contains("applyValidation"))
  }

  @Test
  fun `client properties are the declared clientName, verbatim`() {
    // No inflection step exists: whatever the schema declares is what
    // the client exposes, including irregular and uncountable terms
    // that no pluralizer would produce.
    class Person : EntSchema("people", clientName = "people") {
      override val id = EntId.long()
      val name by string("name")
    }
    class NewsItem : EntSchema("news_items", clientName = "news") {
      override val id = EntId.long()
      val headline by string("headline")
    }
    class Audit : EntSchema("audit_log", clientName = "audit") {
      override val id = EntId.long()
      val action by string("action")
    }
    val schemas = listOf(Person(), NewsItem(), Audit())
    EntSchema.resolveEdges(schemas)

    val output = generateClientFileSpecs(schemas).toString()

    for (prop in listOf("people", "news", "audit")) {
      assert(output.contains("val $prop:")) { "expected client property '$prop'\n$output" }
    }
    // The pluralizer's output for these class names must not appear.
    for (absent in listOf("persons", "newsItems", "audits")) {
      assert(!output.contains("val $absent:")) { "unexpected inflected property '$absent'\n$output" }
    }
  }
}
