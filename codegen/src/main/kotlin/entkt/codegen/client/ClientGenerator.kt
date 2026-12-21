package entkt.codegen.client

import com.squareup.kotlinpoet.AnnotationSpec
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
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.MUST_USE_RETURN_VALUES
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.constructor
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.interfaceType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.ENTITY_PRIVACY_CONFIG
import entkt.codegen.metadata.ENTITY_SCHEMA
import entkt.codegen.metadata.ENTITY_VALIDATION_CONFIG
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.entityPrivacyConfigType
import entkt.codegen.metadata.entityValidationConfigType

/**
 * Emits the top-level `EntClient` that wires every per-schema repo together,
 * plus one same-named file for each generated client-support type.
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
        private val ENTKT_DSL = ClassName("entkt.schema", "EntktDsl")
        private val MUTATION_EXECUTOR = ClassName("entkt.runtime.mutation.execution", "MutationExecutor")
        private val ENTITY_POLICY = ClassName("entkt.runtime.privacy", "EntityPolicy")
        private val TRANSACTION_REQUIREMENT = ClassName("entkt.runtime.mutation", "TransactionRequirement")
        private val UPDATE_CONSISTENCY = ClassName("entkt.runtime.mutation", "UpdateConsistency")
        private val RELATIONSHIP_LOCKING = ClassName("entkt.runtime.mutation", "RelationshipLocking")
        private val CLIENT_TRANSACTION_BINDING = ClassName("entkt.runtime.result", "ClientTransactionBinding")
        private val ENT_INTERCEPTORS_CONFIG = ClassName("entkt.runtime.query", "EntInterceptorsConfig")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpecs(entitySpecs: List<EntityGenerationSpec>): List<FileSpec> {
        // Sort schemas so that FK dependencies are registered before
        // dependents — e.g. User before Friendship (which references User).
        val sorted = topologicalSort(entitySpecs)

        val clientClass = classNames.entClient
        val clientScopeClass = classNames.entClientScope
        val transactionClientClass = classNames.entTransactionClient
        val hookClientScopeFacadeClass = classNames.hookClientScope
        val newHookClientScope = MemberName(packageName, "newEntHookClientScopeForInternalUse")
        val configClass = classNames.entClientConfig
        val hooksClass = classNames.entClientHooks
        val t = TypeVariableName("T")

        // Generated EntClient reads / writes the
        // `entityInterceptors` property (marked `@EntktInternal`
        // below) during init, clone, and per-terminal interceptor
        // lookup. The file-level OptIn covers all those access
        // sites; application code that wants to reach the raw
        // EntInterceptorsConfig must add its own
        // `@OptIn(EntktInternal::class)` and own the consequences
        // (untyped scope-key-keyed registration can pair a
        // QueryInterceptor<Viewer, E> with the wrong scope).
        val hooksType = buildHooksClass(hooksClass, entitySpecs)

        // Generate EntClientPolicies
        val policiesClass = classNames.entClientPolicies
        val policiesType = buildPoliciesClass(policiesClass, entitySpecs)

        // Generate EntClientInterceptors (per-entity + global registration DSL)
        val interceptorsClass = classNames.entClientInterceptors
        val interceptorsType = buildInterceptorsClass(interceptorsClass, entitySpecs)

        // Generate EntClientConfig
        val configType = buildConfigClass(
            configClass,
            hooksClass,
            policiesClass,
            interceptorsClass,
        )

        // Generate EntClient
        val configLambda = LambdaTypeName.get(
            receiver = configClass,
            returnType = UNIT,
        )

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

        val clientScopeType = buildClientScope(clientScopeClass, sorted)
        val hookClientScopeType = buildHookClientScopeFacade(
            clientClass,
            clientScopeClass,
            hookClientScopeFacadeClass,
        )
        val transactionClientType = buildTransactionClient(
            clientClass,
            clientScopeClass,
            transactionClientClass,
        )

        return buildList {
            add(buildClientFile(hooksType))
            add(buildClientFile(policiesType))
            add(buildClientFile(interceptorsType))
            add(buildClientFile(configType))
            add(buildClientFile(clientScopeType))
            add(
                buildClientFile(requireNotNull(hookClientScopeType.name)) {
                    addFunction(
                        buildHookClientScopeFactory(
                            clientClass,
                            clientScopeClass,
                            hookClientScopeFacadeClass,
                        ),
                    )
                    addType(hookClientScopeType)
                },
            )
            add(buildClientFile(transactionClientType))
            add(buildClientFile(typeSpec))
        }
    }

    /** Emit one generated top-level client type in its own same-named file. */
    private fun buildClientFile(type: TypeSpec): FileSpec =
        buildClientFile(requireNotNull(type.name)) { addType(type) }

    /** Emit a generated client-support file with the internal API opt-in. */
    private fun buildClientFile(
        fileName: String,
        content: FileSpec.Builder.() -> Unit,
    ): FileSpec = kotlinFile(packageName, fileName) {
        addAnnotation(annotation(ClassName("kotlin", "OptIn")) {
            useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
            addMember("%T::class", ClassName("entkt.query", "EntktInternal"))
        })
        content(this)
    }

    private fun buildHooksClass(
        hooksClass: ClassName,
        entitySpecs: List<EntityGenerationSpec>,
    ): TypeSpec {
        // Every hooks property is assigned by one of two constructors: the public one
        // starts empty, and the private one copies another instance for deepCopy().
        val emptyHooks = CodeBlock.builder()
        val copiedHooks = CodeBlock.builder()
        return classType(hooksClass) {
            addAnnotation(annotation(ENTKT_DSL))
            for (entitySpec in entitySpecs) {
                val entityHooks = entityHooksType(classNames, entitySpec.entityName)
                val propName = entitySpec.clientName
                property(propName, entityHooks) {
                    addModifiers(KModifier.INTERNAL)
                }
                emptyHooks.addStatement("%L = %T()", propName, ENTITY_HOOKS)
                copiedHooks.addStatement("%L = source.%L.deepCopy()", propName, propName)

                function(propName) {
                    parameter(
                        "block",
                        LambdaTypeName.get(receiver = entityHooks, returnType = UNIT),
                    )
                    statement("%L.apply(block)", propName)
                }
            }
            addFunction(constructor { addCode(emptyHooks.build()) })
            addFunction(
                constructor {
                    addModifiers(KModifier.PRIVATE)
                    parameter("source", hooksClass)
                    addCode(copiedHooks.build())
                },
            )
            // Copies every entity's hooks, so later registrations on this instance
            // do not reach the copy.
            function("deepCopy", hooksClass) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
                statement("return %T(this)", hooksClass)
            }
        }
    }

    private fun buildConfigClass(
        configClass: ClassName,
        hooksClass: ClassName,
        policiesClass: ClassName,
        interceptorsClass: ClassName,
    ): TypeSpec {
        val hooksBlockLambda = LambdaTypeName.get(
            receiver = hooksClass,
            returnType = UNIT,
        )
        val policiesBlockLambda = LambdaTypeName.get(
            receiver = policiesClass,
            returnType = UNIT,
        )
        val interceptorsBlockLambda = LambdaTypeName.get(
            receiver = interceptorsClass,
            returnType = UNIT,
        )
        return classType(configClass) {
            addAnnotation(annotation(ENTKT_DSL))
            // The three nested configurations are assigned by one of two constructors: the
            // public one starts empty, and the private one copies another instance for deepCopy().
            property("hooksConfig", hooksClass) {
                addModifiers(KModifier.INTERNAL)
            }
            property("policiesConfig", policiesClass) {
                addModifiers(KModifier.INTERNAL)
            }
            property("interceptorsConfig", interceptorsClass) {
                addModifiers(KModifier.INTERNAL)
            }
                // Configurable per-client transaction requirement. The config
                // exposes it as a public DSL property so callers write
                // `EntClient(driver) { transactionRequirement = TransactionRequirement.RequiredForAllWrites }`.
            property("transactionRequirement", TRANSACTION_REQUIREMENT) {
                mutable(true)
                initializer("%T.Optional", TRANSACTION_REQUIREMENT)
            }
                // Configurable client-wide default UpdateConsistency. The
                // per-save `consistency = ...` argument on `update(...)`
                // always overrides this default.
            property("defaultUpdateConsistency", UPDATE_CONSISTENCY) {
                mutable(true)
                initializer("%T.ReadCurrent", UPDATE_CONSISTENCY)
            }
                // Configurable client-wide default RelationshipLocking.
                // The per-save `relationshipLocking = ...` argument
                // on `update(...)` always overrides this default.
            property("defaultRelationshipLocking", RELATIONSHIP_LOCKING) {
                mutable(true)
                initializer("%T.OwnerOnly", RELATIONSHIP_LOCKING)
            }
            function("hooks") {
                parameter("block", hooksBlockLambda)
                statement("hooksConfig.apply(block)")
            }
            function("policies") {
                parameter("block", policiesBlockLambda)
                statement("policiesConfig.apply(block)")
            }
            function("interceptors") {
                parameter("block", interceptorsBlockLambda)
                statement("interceptorsConfig.apply(block)")
            }
            addFunction(
                constructor {
                    statement("hooksConfig = %T()", hooksClass)
                    statement("policiesConfig = %T()", policiesClass)
                    statement("interceptorsConfig = %T()", interceptorsClass)
                },
            )
            addFunction(
                constructor {
                    addModifiers(KModifier.PRIVATE)
                    parameter("source", configClass)
                    statement("hooksConfig = source.hooksConfig.deepCopy()")
                    statement("policiesConfig = source.policiesConfig.deepCopy()")
                    statement("interceptorsConfig = source.interceptorsConfig.deepCopy()")
                    statement("transactionRequirement = source.transactionRequirement")
                    statement("defaultUpdateConsistency = source.defaultUpdateConsistency")
                    statement("defaultRelationshipLocking = source.defaultRelationshipLocking")
                },
            )
            // Copies the nested configurations and the settings, so later changes to this
            // instance do not reach the copy. A client is constructed from such a copy.
            function("deepCopy", configClass) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
                statement("return %T(this)", configClass)
            }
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

    /**
     * Public transaction-scoped client capability. It delegates every
     * repository operation to the hidden transaction-bound [EntClient]
     * while deliberately omitting `withTransaction`, so nested client
     * transactions fail at compile time rather than at execution.
     */
    private fun buildTransactionClient(
        clientClass: ClassName,
        clientScopeClass: ClassName,
        transactionClientClass: ClassName,
    ): TypeSpec {
        return classType(transactionClientClass) {
            primaryConstructor {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
                parameter("client", clientClass)
            }
            addSuperinterface(clientScopeClass, "client")
        }
    }

    /**
     * Repository capability shared by root and transaction-scoped clients.
     * It deliberately omits transaction entry and configuration APIs, so
     * helpers can operate on either client without
     * regaining capabilities that are invalid from nested contexts.
     */
    private fun buildClientScope(
        clientScopeClass: ClassName,
        entitySpecs: List<EntityGenerationSpec>,
    ): TypeSpec {
        return interfaceType(clientScopeClass) {
            for (entitySpec in entitySpecs) {
                property(entitySpec.clientName, classNames.repo(entitySpec.entityName)) {
                    addModifiers(KModifier.ABSTRACT)
                }
            }
        }
    }

    /**
     * Actual object handed to hook states. Although both public clients
     * implement [clientScopeClass], passing either concrete client would let
     * application code cast back to it and recover broader capabilities. This
     * private facade exposes only the common interface while delegating to the
     * repositories already bound to the correct driver and transaction.
     */
    private fun buildHookClientScopeFacade(
        clientClass: ClassName,
        clientScopeClass: ClassName,
        facadeClass: ClassName,
    ): TypeSpec {
        return classType(facadeClass) {
            addModifiers(KModifier.PRIVATE)
            primaryConstructor { parameter("client", clientClass) }
            addSuperinterface(clientScopeClass, "client")
        }
    }

    /** Keep the concrete hook facade file-private while allowing EntClient to construct it. */
    private fun buildHookClientScopeFactory(
        clientClass: ClassName,
        clientScopeClass: ClassName,
        facadeClass: ClassName,
    ): FunSpec = function("newEntHookClientScopeForInternalUse", clientScopeClass) {
        addAnnotation(ClassName("entkt.query", "EntktInternal"))
        addModifiers(KModifier.INTERNAL)
        parameter("client", clientClass)
        statement("return %T(client)", facadeClass)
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

    /**
     * `EntClientInterceptors` is the receiver of the
     * `interceptors { ... }` config block. Holds an
     * [EntInterceptorsConfig] internally and exposes one DSL
     * method per entity (e.g. `posts(name = ..., interceptor)`)
     * plus `global(name, interceptor)`.
     *
     * Generated DSL surface:
     *
     *     EntClient(driver) {
     *         interceptors {
     *             posts(TenantReadInterceptor(...), name = "tenant-scope")
     *             global(EnforceMaxLimit(...), name = "global-max-limit")
     *         }
     *     }
     *
     * Name validation (mandatory, framework: prefix reserved,
     * unique within scope) lives in EntInterceptorsConfig at the
     * runtime layer; the generated DSL methods just forward.
     */
    private fun buildInterceptorsClass(
        interceptorsClass: ClassName,
        entitySpecs: List<EntityGenerationSpec>,
    ): TypeSpec {
        val interceptorsConfigType = ENT_INTERCEPTORS_CONFIG.parameterizedBy(viewer)
        val QUERY_INTERCEPTOR = ClassName("entkt.runtime.query", "QueryInterceptor")
        val GLOBAL_QUERY_INTERCEPTOR =
            ClassName("entkt.runtime.query", "GlobalQueryInterceptor").parameterizedBy(viewer)

        return classType(interceptorsClass) {
            addAnnotation(annotation(ENTKT_DSL))
            // `config` is the raw `EntInterceptorsConfig` that holds
            // the per-entity and global interceptor lists. Marked
            // `@EntktInternal internal` so application code in the
            // `interceptors { ... }` block can't reach it as
            // `config.addEntity("posts", ..., QueryInterceptor<Viewer, User> { ... })`
            // and bypass the typed DSL — `addEntity` itself is also
            // `@EntktInternal` (defense in depth). The typed helper
            // methods below (`posts(...)`, `users(...)`, `global(...)`)
            // live in a generated client-support file which carries
            // `@file:OptIn(EntktInternal::class)`, so the call sites
            // here compile cleanly.
            //
            // It is assigned by one of two constructors: the public one starts
            // empty, and the private one copies another instance for deepCopy().
            property("config", interceptorsConfigType) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
            }
            addFunction(constructor { statement("config = %T()", interceptorsConfigType) })
            addFunction(
                constructor {
                    addModifiers(KModifier.PRIVATE)
                    parameter("source", interceptorsClass)
                    statement("config = source.config.deepCopy()")
                },
            )

        // Per-entity DSL methods: `posts(interceptor, name = "...")`.
        for (entitySpec in entitySpecs) {
            val entityClass = classNames.entity(entitySpec.entityName)
            val propName = entitySpec.clientName
            val interceptorType = QUERY_INTERCEPTOR.parameterizedBy(viewer, entityClass)
            function(propName) {
                parameter("interceptor", interceptorType)
                parameter("name", String::class.asClassName())
                statement(
                        "config.addEntity(%S, name, interceptor)",
                        propName,
                    )
            }
        }

        // Global: `global(interceptor, name = "...")`.
            function("global") {
                parameter("interceptor", GLOBAL_QUERY_INTERCEPTOR)
                parameter("name", String::class.asClassName())
                statement("config.addGlobal(name, interceptor)")
            }
            // Copies the registrations, so later registrations on this instance
            // do not reach the copy.
            function("deepCopy", interceptorsClass) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
                statement("return %T(this)", interceptorsClass)
            }
        }
    }

    private fun buildPoliciesClass(
        policiesClass: ClassName,
        entitySpecs: List<EntityGenerationSpec>,
    ): TypeSpec {
        // Every config property is assigned by one of two constructors: the public one
        // starts empty, and the private one copies another instance for deepCopy().
        val emptyConfigs = CodeBlock.builder()
        val copiedConfigs = CodeBlock.builder()
        return classType(policiesClass) {
            addAnnotation(annotation(ENTKT_DSL))
            for (entitySpec in entitySpecs) {
                val entityClass = classNames.entity(entitySpec.entityName)
                val policyScopeClass = classNames.policyScope(entitySpec.entityName)
                val privacyConfigType = entityPrivacyConfigType(classNames, entitySpec.entityName, viewer)
                val validationConfigType = entityValidationConfigType(classNames, entitySpec.entityName)
                val propName = entitySpec.clientName
                val policyType = ENTITY_POLICY.parameterizedBy(entityClass, policyScopeClass)

                property("${propName}PrivacyConfig", privacyConfigType) {
                    addModifiers(KModifier.INTERNAL)
                }
                emptyConfigs.addStatement("%LPrivacyConfig = %T()", propName, ENTITY_PRIVACY_CONFIG)
                copiedConfigs.addStatement(
                    "%LPrivacyConfig = source.%LPrivacyConfig.deepCopy()",
                    propName,
                    propName,
                )

                property("${propName}ValidationConfig", validationConfigType) {
                    addModifiers(KModifier.INTERNAL)
                }
                emptyConfigs.addStatement("%LValidationConfig = %T()", propName, ENTITY_VALIDATION_CONFIG)
                copiedConfigs.addStatement(
                    "%LValidationConfig = source.%LValidationConfig.deepCopy()",
                    propName,
                    propName,
                )

                // DSL method: users(policy)
                function(propName) {
                    parameter("policy", policyType)
                    statement(
                        "policy.configure(%T(%LPrivacyConfig, %LValidationConfig))",
                        policyScopeClass,
                        propName,
                        propName,
                    )
                }
            }
            addFunction(constructor { addCode(emptyConfigs.build()) })
            addFunction(
                constructor {
                    addModifiers(KModifier.PRIVATE)
                    parameter("source", policiesClass)
                    addCode(copiedConfigs.build())
                },
            )
            // Copies every entity's privacy and validation configuration, so later
            // registrations on this instance do not reach the copy.
            function("deepCopy", policiesClass) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
                statement("return %T(this)", policiesClass)
            }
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
