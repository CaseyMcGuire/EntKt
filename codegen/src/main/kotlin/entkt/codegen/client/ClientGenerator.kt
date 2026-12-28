package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.TypeVariableName
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.MUST_USE_RETURN_VALUES
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.constructor
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.ENTITY_SCHEMA
import entkt.codegen.metadata.EntityGenerationSpec

/**
 * Generates `EntClient`, the top-level client that wires every per-schema repo together.
 *
 * The client takes a [DatabaseDriver] and an optional configuration lambda:
 *
 * ```kotlin
 * val client = EntClient(driver) {
 *     hooks {
 *         users {
 *             beforeSave { it.updatedAt = Instant.now() }
 *         }
 *     }
 * }
 * ```
 *
 * Configuration is copied before repositories are constructed, so each
 * repository receives its complete hooks, privacy, and validation inputs in
 * its constructor. Transactional clients reuse that same copied
 * configuration; viewer identity remains operation-scoped.
 */
internal class ClientGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val MUTATION_EXECUTOR = ClassName("entkt.runtime.mutation.execution", "MutationExecutor")
        private val UPDATE_CONSISTENCY = ClassName("entkt.runtime.mutation", "UpdateConsistency")
        private val RELATIONSHIP_LOCKING = ClassName("entkt.runtime.mutation", "RelationshipLocking")
        private val CLIENT_TRANSACTION_BINDING = ClassName("entkt.runtime.result", "ClientTransactionBinding")
        private val ENT_INTERCEPTORS_CONFIG = ClassName("entkt.runtime.query", "EntInterceptorsConfig")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpecs: List<EntityGenerationSpec>): FileSpec {
        // Sort schemas so that FK dependencies are registered before
        // dependents — e.g. User before Friendship (which references User).
        val sorted = topologicalSort(entitySpecs)

        val clientClass = classNames.entClient
        val clientScopeClass = classNames.entClientScope
        val transactionClientClass = classNames.entTransactionClient
        val newHookClientScope = MemberName(packageName, "newEntHookClientScopeForInternalUse")
        val configClass = classNames.entClientConfig
        val t = TypeVariableName("T")
        val configLambda = LambdaTypeName.get(
            receiver = configClass,
            returnType = UNIT,
        )

        // Generated EntClient reads / writes the
        // `entityInterceptors` property (marked `@EntktInternal`
        // below) during init, clone, and per-terminal interceptor
        // lookup. The file-level OptIn covers all those access
        // sites; application code that wants to reach the raw
        // EntInterceptorsConfig must add its own
        // `@OptIn(EntktInternal::class)` and own the consequences
        // (untyped scope-key-keyed registration can pair a
        // QueryInterceptor<Viewer, E> with the wrong scope).
        val typeSpec = classType(classNames.entClient) {
            addAnnotation(MUST_USE_RETURN_VALUES)
            // EntClient satisfies the generated read-runtime contract, so
            // repos construct queries exactly as before the contract
            // existed — the query constructors' `EntReadRuntime?` accepts
            // the full client by upcast.
            addSuperinterface(classNames.entReadRuntime)
            addSuperinterface(clientScopeClass)
            primaryConstructor {
                addModifiers(KModifier.PRIVATE)
                parameter("driver", DRIVER)
                parameter("configuration", configClass)
                parameter("transactionBinding", CLIENT_TRANSACTION_BINDING)
            }
            addFunction(constructor {
                parameter("driver", DRIVER)
                parameter("config", configLambda) { defaultValue("{}") }
                callThisConstructor(
                    CodeBlock.of("driver"),
                    CodeBlock.of("%T().apply(config).deepCopy()", configClass),
                    CodeBlock.of("%T.forRootClient(driver)", CLIENT_TRANSACTION_BINDING),
                )
            })
            // Batch-register the complete schema set while initializing
            // the driver property. Each repository registers its own schema
            // from a later property initializer, so this is the earliest
            // point at which the complete set is available.
            //
            // Drivers that materialize storage need the whole set at
            // once: foreign keys between mutually-referencing entities
            // have no valid one-schema-at-a-time creation order. The
            // per-repo `register` calls that follow hit the driver's
            // already-registered fast path.
            property("driver", DRIVER) {
                addModifiers(KModifier.PRIVATE)
                initializer("driver.also { it.registerAll(SCHEMAS) }")
            }
            property("configuration", configClass) {
                addModifiers(KModifier.PRIVATE)
                initializer("configuration")
            }
            // The transaction this client runs in, if any. A root client has none.
            property("transactionBinding", CLIENT_TRANSACTION_BINDING) {
                addModifiers(KModifier.PRIVATE)
                initializer("transactionBinding")
            }
            // The one executor that every repository of this client runs its mutations through.
            property("mutationExecutor", MUTATION_EXECUTOR) {
                addModifiers(KModifier.INTERNAL)
                initializer(
                    "%T(driver, configuration.transactionRequirement, transactionBinding)",
                    MUTATION_EXECUTOR,
                )
            }
            property("defaultUpdateConsistency", UPDATE_CONSISTENCY) {
                addModifiers(KModifier.INTERNAL)
                initializer("configuration.defaultUpdateConsistency")
            }
                // Client-wide default RelationshipLocking for symmetric
                // link-table M2M writes. The per-save
                // `relationshipLocking = ...` argument on `update(...)`
                // always overrides this default. OwnerOnly = the existing
                // always-on owner-edge serialization only.
            property("defaultRelationshipLocking", RELATIONSHIP_LOCKING) {
                addModifiers(KModifier.INTERNAL)
                initializer("configuration.defaultRelationshipLocking")
            }
                // Interceptor registrations copied at client construction
                // and shared unchanged with transaction clients.
                // The read query resolver uses this configuration at each terminal.
                //
                // Marked `@EntktInternal` so same-module application
                // code can't reach the raw EntInterceptorsConfig and
                // call `addEntity(scopeKey: String, ..., QueryInterceptor<Viewer, E>)`
                // with an arbitrary E — `entityInterceptorsFor<E>(scopeKey)`
                // does an unchecked cast keyed on the scopeKey string,
                // so a wrong-entity QueryInterceptor would silently
                // bind to a different repo's scope. Generated code
                // reaches it via @file:OptIn at the top of this file.
                //
                // `override` (public getter) satisfies EntReadRuntime; the
                // marker kept on the override gates application access.
            property(
                    "entityInterceptors",
                    ENT_INTERCEPTORS_CONFIG.parameterizedBy(viewer),
                ) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.OVERRIDE)
                initializer("configuration.interceptorsConfig.config")
            }
                // Hook contexts expose a stable repository capability rather
                // than this full client. The private facade prevents a cast
                // from restoring withTransaction or configuration APIs.
            property("hookClientScopeForInternalUse", clientScopeClass) {
                addModifiers(KModifier.INTERNAL)
                initializer("%M(this)", newHookClientScope)
            }
            addProperties(sorted.map { buildRepoProperty(it) })
            addProperty(buildReadOnlyClientProperty(sorted))
            function("checkReadExecution") {
                addModifiers(KModifier.OVERRIDE)
                statement("transactionBinding.checkClientOperation()")
            }
            addFunction(buildWithTransaction(clientClass, transactionClientClass, t))
            addType(buildCompanionObject(sorted))
        }

        return kotlinFile(packageName, requireNotNull(typeSpec.name)) {
            addAnnotation(entktInternalFileOptIn())
            addType(typeSpec)
        }
    }

    private fun buildWithTransaction(
        clientClass: ClassName,
        transactionClientClass: ClassName,
        t: TypeVariableName,
    ): FunSpec {
        val transactionScope = ClassName("entkt.runtime.result", "TransactionScope")
        val transactionResult = ClassName("entkt.runtime.result", "TransactionResult")
        // The binding runs the transaction. This adapter only builds the transaction's EntClient and
        // returns the facade over it: EntTransactionClient has no withTransaction, so a nested
        // client transaction cannot be written through the supported API.
        val body = codeBlock {
            beginControlFlow(
                "val buildTransactionClient = { txDriver: %T, txBinding: %T ->",
                DRIVER,
                CLIENT_TRANSACTION_BINDING,
            )
            statement("%T(%T(txDriver, configuration, txBinding))", transactionClientClass, clientClass)
            endControlFlow()
            statement("return transactionBinding.runTransaction(driver, isolation, buildTransactionClient, block)")
        }

        return function("withTransaction", transactionResult.parameterizedBy(t)) {
            addTypeVariable(t)
            parameter("isolation", ClassName("entkt.runtime.driver", "IsolationLevel").copy(nullable = true)) {
                defaultValue("null")
            }
            parameter(
                "block",
                LambdaTypeName.get(
                    receiver = transactionScope,
                    parameters = listOf(ParameterSpec.unnamed(transactionClientClass)),
                    returnType = t,
                ),
            )
            addCode(body)
        }
    }

    private fun buildCompanionObject(entitySpecs: List<EntityGenerationSpec>): TypeSpec {
        val listType = ClassName("kotlin.collections", "List")
            .parameterizedBy(ENTITY_SCHEMA)
        val value = codeBlock {
            add("listOf(\n")
            for ((index, entitySpec) in entitySpecs.withIndex()) {
                val suffix = if (index < entitySpecs.lastIndex) "," else ""
                add("  %T.SCHEMA$suffix\n", classNames.entity(entitySpec.entityName))
            }
            add(")")
        }
        return entkt.codegen.kotlinpoet.companionObject {
            property("SCHEMAS", listType) { initializer(value) }
        }
    }

    private fun buildRepoProperty(entitySpec: EntityGenerationSpec): PropertySpec {
        val repoClass = classNames.repo(entitySpec.entityName)
        val propertyName = entitySpec.clientName
        // Covariant override of EntReadRuntime's `${prop}: ${Entity}ReadSurface`
        // accessor — the repo IS the entity's read surface, narrowed to the
        // full repo type for application callers.
        return property(propertyName, repoClass) {
            addModifiers(KModifier.OVERRIDE)
            initializer(
                "%T(\n" +
                    "  driver = driver,\n" +
                    "  client = this,\n" +
                    "  configuredHooks = configuration.hooksConfig.%L,\n" +
                    "  configuredPrivacy = configuration.policiesConfig.%LPrivacyConfig,\n" +
                    "  configuredValidation = configuration.policiesConfig.%LValidationConfig,\n" +
                    ")",
                repoClass,
                propertyName,
                propertyName,
                propertyName,
            )
        }
    }

    /** One stable, contextless read-only client shared by every rule context. */
    private fun buildReadOnlyClientProperty(entitySpecs: List<EntityGenerationSpec>): PropertySpec {
        val clientClass = classNames.readOnlyEntClient
        val implClass = classNames.readOnlyEntClientImpl
        val body = codeBlock {
            add("lazy { %T(\n", implClass)
            add("  driver,\n")
            add("  entityInterceptors,\n")
            add("  transactionBinding,\n")
            for (entitySpec in entitySpecs) add("  %L,\n", entitySpec.clientName)
            add(") }\n")
        }
        return property("readOnlyClient", clientClass) {
            addModifiers(KModifier.INTERNAL)
            delegate(body)
        }
    }
}

/**
 * Topologically sort entities so that FK dependencies come before the
 * entities that reference them. Falls back to the original order for
 * entities with no dependency relationship (stable sort).
 *
 * Shared by [ClientGenerator], [ReadRuntimeGenerator], and
 * [ReadClientGenerator] so the per-entity accessor order is identical
 * across `EntClient`, `EntReadRuntime`, and `ReadOnlyEntClient` — and so
 * `buildReadOnlyClientProperty()`'s positional host arguments line up with
 * `ReadOnlyEntClientImpl`'s constructor parameters.
 */
internal fun topologicalSort(entitySpecs: List<EntityGenerationSpec>): List<EntityGenerationSpec> {
    val schemaToEntitySpec = entitySpecs.associateBy { entitySpec -> entitySpec.schema }
    // Build adjacency: entity → set of entities it depends on (FK targets)
    val deps = entitySpecs.associate { entitySpec ->
        entitySpec to entitySpec.schema.edges()
            .filter { edge -> edge.kind is entkt.schema.EdgeKind.BelongsTo }
            .mapNotNull { edge -> schemaToEntitySpec[edge.target] }
            .toSet()
    }

    val result = mutableListOf<EntityGenerationSpec>()
    val visited = mutableSetOf<EntityGenerationSpec>()
    val visiting = mutableSetOf<EntityGenerationSpec>() // cycle guard

    fun visit(entitySpec: EntityGenerationSpec) {
        if (entitySpec in visited) return
        if (entitySpec in visiting) return // cycle — break it
        visiting.add(entitySpec)
        for (dep in deps[entitySpec].orEmpty()) {
            visit(dep)
        }
        visiting.remove(entitySpec)
        visited.add(entitySpec)
        result.add(entitySpec)
    }

    for (entitySpec in entitySpecs) visit(entitySpec)
    return result
}
