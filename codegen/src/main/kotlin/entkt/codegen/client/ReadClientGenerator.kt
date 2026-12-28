package entkt.codegen.client

import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.MUST_USE_RETURN_VALUES
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.body
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.interfaceType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.toTypeName
import entkt.codegen.metadata.viewerContextType
import entkt.codegen.query.QuerySurface

/**
 * Emits the read-only client surface shared validation and privacy rule
 * contexts expose to rule code: the `ReadOnlyEntClient` interface, its
 * internal `ReadOnlyEntClientImpl`, and one
 * `${Entity}ReadRepo` per schema.
 *
 * Privacy and validation rules receive the same stable, contextless client.
 * Every nested terminal takes a `ViewerContext` explicitly: privacy rules
 * normally pass `context.viewerContext`, while validation rules normally pass
 * `context.readViewerContext`. The client type intentionally does not enforce
 * that convention because callers may explicitly choose another context.
 *
 * Each read repo exposes the read surface only — the byId family, the
 * `query { }` DSL returning `${Entity}ReadQuery`, and the read-only
 * index helpers. Refinement and traversal preserve this separate query
 * family; it is not a narrowed reference to a full-client query object.
 * The write
 * surface (create / update / save / delete* / edge mutators /
 * `withTransaction` / config setters) simply does not
 * exist on these types, so rule code calling it is a compile error —
 * the read-only guarantee is structural, not conventional.
 *
 * Queries and index stages constructed through these repos receive the
 * `ReadOnlyEntClientImpl` as their [EntReadRuntime], never an `EntClient`
 * — no rule-reachable object holds a full client, even privately. The
 * public interface does not extend `EntReadRuntime`; that framework-internal
 * contract stays on the implementation. LOAD-privacy behavior is delegated
 * to the host client's repos (typed as the narrow read surfaces), so
 * `evaluateLoadPrivacy` behaves identically through
 * the read-only client.
 *
 * Construction is framework-internal: each `EntClient` constructs one stable
 * implementation, and transaction clients construct one over their transaction
 * driver. The implementation constructor carries
 * `@EntktInternal internal`; that is a deliberate-use gate, not a security
 * boundary — see the marker's KDoc.
 */
internal class ReadClientGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val PRIVACY_EVALUATION = ClassName("entkt.runtime.privacy", "PrivacyEvaluation")
        private val LIST = ClassName("kotlin.collections", "List")
        private val ENT_INTERCEPTORS_CONFIG = ClassName("entkt.runtime.query", "EntInterceptorsConfig")
        private val ENTKT_INTERNAL = ClassName("entkt.query", "EntktInternal")
        private val ENT_RULE_CLIENT = ClassName("entkt.runtime.rule", "EntRuleClient")
        private val CLIENT_TRANSACTION_BINDING = ClassName("entkt.runtime.result", "ClientTransactionBinding")
        private val PREDICATE = ClassName("entkt.query", "Predicate")
        private val OP = ClassName("entkt.query", "Op")
        private val READ_OPERATION = ClassName("entkt.runtime.query", "ReadOperation")
        private val READ_RESULT = ClassName("entkt.runtime.result", "ReadResult")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)

    /**
     * The read repositories are declared in the order of [entitySpecs]. The client's accessors and
     * constructor parameters follow [entitySpecsInDependencyOrder], the order in which `EntClient` passes
     * its repositories.
     */
    fun generateFileSpec(
        entitySpecs: List<EntityGenerationSpec>,
        entitySpecsInDependencyOrder: List<EntityGenerationSpec>,
    ): FileSpec {
        return kotlinFile(packageName, classNames.readOnlyEntClient.simpleName) {
            // The impl implements the `@EntktInternal`-guarded
            // EntReadRuntime, the repos implement the guarded read
            // surfaces, and the constructors are themselves guarded; the
            // file-level OptIn consumes the requirement here without
            // propagating it to rule code.
            addAnnotation(entktInternalFileOptIn())

            for (entitySpec in entitySpecs) {
                addType(buildReadRepo(entitySpec))
            }
            addType(buildClientInterface(entitySpecsInDependencyOrder))
            addType(buildClientImpl(entitySpecsInDependencyOrder))
        }
    }

    private fun buildReadRepo(entitySpec: EntityGenerationSpec): TypeSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)
        val queryClass = classNames.query(entityName, QuerySurface.ReadOnly)
        val indexesClass = classNames.indexes(entityName, QuerySurface.ReadOnly)
        val readSurfaceClass = classNames.readSurface(entityName)
        val idType = entitySpec.schema.id.type.toTypeName()

        return classType(classNames.readRepo(entityName)) {
            addAnnotation(MUST_USE_RETURN_VALUES)
            addSuperinterface(readSurfaceClass)
            primaryConstructor {
                addAnnotation(ENTKT_INTERNAL)
                addModifiers(KModifier.INTERNAL)
                parameter("driver", DRIVER)
                parameter("host", readSurfaceClass)
            }
            property("driver", DRIVER) {
                addModifiers(KModifier.PRIVATE)
                initializer("driver")
            }
            property(
                // The host client's repo, narrowed to the read surface: the
                // LOAD-privacy delegation target. The narrow type keeps the
                // no-writes guarantee structural — no member anywhere in the
                // read client's object graph is typed EntClient or
                // ${entityName}Repo.
                "host",
                readSurfaceClass,
            ) {
                addModifiers(KModifier.PRIVATE)
                initializer("host")
            }
            property(
                // Set by ReadOnlyEntClientImpl's init block (the client and its
                // repos reference each other, mirroring the EntClient/repo
                // wiring).
                "runtime",
                classNames.entReadRuntime,
            ) {
                addModifiers(KModifier.INTERNAL, KModifier.LATEINIT)
                mutable(true)
            }
            function(
                "evaluateLoadPrivacy",
                returnType = PRIVACY_EVALUATION.parameterizedBy(entityClass),
            ) {
                addModifiers(KModifier.OVERRIDE)
                parameter("viewerContext", viewerContext)
                parameter("entities", LIST.parameterizedBy(entityClass))
                statement("return host.evaluateLoadPrivacy(viewerContext, entities)")
            }
            addFunction(buildQueryEntry(classNames.queryScope(entityName), queryClass, clientRef = "runtime"))
            // Read-only index stages must return read-only queries too, not
            // recover the full-client query surface through an index helper.
            if (entitySpec.indexHelperTree != null) {
                addProperty(buildIndexesProperty(indexesClass, clientRef = "runtime"))
            }
            addFunction(buildFindById(entityClass, queryClass, idType, viewerContext))
        }
    }

    private fun buildClientInterface(sorted: List<EntityGenerationSpec>): TypeSpec {
        return interfaceType(classNames.readOnlyEntClient) {
            addSuperinterface(ENT_RULE_CLIENT)
            for (entitySpec in sorted) {
                property(entitySpec.clientName, classNames.readRepo(entitySpec.entityName)) {
                    addModifiers(KModifier.ABSTRACT)
                }
            }
        }
    }

    private fun buildClientImpl(sorted: List<EntityGenerationSpec>): TypeSpec {
        return classType(classNames.readOnlyEntClientImpl) {
            addAnnotation(ENTKT_INTERNAL)
            addModifiers(KModifier.INTERNAL)
            addSuperinterface(classNames.readOnlyEntClient)
            addSuperinterface(classNames.entReadRuntime)

            primaryConstructor {
                parameter("driver", DRIVER)
                parameter("entityInterceptors", ENT_INTERCEPTORS_CONFIG.parameterizedBy(viewer))
                parameter("transactionBinding", CLIENT_TRANSACTION_BINDING)
                for (entitySpec in sorted) {
                    parameter(
                        "${entitySpec.clientName}Host",
                        classNames.readSurface(entitySpec.entityName),
                    )
                }
            }

            property("transactionBinding", CLIENT_TRANSACTION_BINDING) {
                addModifiers(KModifier.PRIVATE)
                initializer("transactionBinding")
            }
            property(
                // Same instance as the host client's registry, same
                // `@EntktInternal` guard on the override. KotlinPoet merges
                // this same-name-initialized property into the constructor, so
                // the marker needs the `property:` use-site target — opt-in
                // markers can't annotate a parameter.
                "entityInterceptors",
                ENT_INTERCEPTORS_CONFIG.parameterizedBy(viewer),
            ) {
                addAnnotation(
                    annotation(ENTKT_INTERNAL) {
                        useSiteTarget(AnnotationSpec.UseSiteTarget.PROPERTY)
                    },
                )
                addModifiers(KModifier.OVERRIDE)
                initializer("entityInterceptors")
            }
            for (entitySpec in sorted) {
                val propName = entitySpec.clientName
                val repoClass = classNames.readRepo(entitySpec.entityName)
                property(
                    // One override satisfies both supertypes: ReadOnlyEntClient's
                    // `${prop}: ${Entity}ReadRepo` accessor exactly, and
                    // EntReadRuntime's `${prop}: ${Entity}ReadSurface`
                    // accessor covariantly.
                    propName,
                    repoClass,
                ) {
                    addModifiers(KModifier.OVERRIDE)
                    initializer("%T(driver, %LHost)", repoClass, propName)
                }
            }

            addInitializerBlock(
                codeBlock {
                    for (entitySpec in sorted) {
                        statement("%L.runtime = this", entitySpec.clientName)
                    }
                },
            )

            function("checkReadExecution") {
                addModifiers(KModifier.OVERRIDE)
                statement("transactionBinding.checkClientOperation()")
            }
        }
    }

    /**
     * `findById(id): ReadResult<Entity?>` — the canonical primary-key
     * lookup. `Success(entity)` is presence, `Success(null)` is
     * authoritative absence, and a selected-but-denied row is
     * `Failed(EntPrivacyDeniedException(Root, listOf(denial)))`.
     * Privacy-as-absence is the explicit `visibleOrNull()` projection on
     * the result; throwing behavior is `getOrThrow()`. The name follows
     * Kotlin's nullable `find()` convention: the `ReadResult<Entity?>`
     * signature states that absence is a successful null payload.
     */
    private fun buildFindById(
        entityClass: ClassName,
        queryClass: ClassName,
        idType: TypeName,
        viewerContext: TypeName,
    ): FunSpec {
        val resultType = READ_RESULT.parameterizedBy(entityClass.copy(nullable = true))
        return function("findById", returnType = resultType) {
            parameter("viewerContext", viewerContext)
            parameter("id", idType)
            body {
                add("val query = %T(driver, runtime)\n", queryClass)
                add("return query.readOne(\n")
                add("  viewerContext = viewerContext,\n")
                add("  operation = %T.BY_ID,\n", READ_OPERATION)
                add(
                    "  structuralPredicates = listOf(%T.Leaf<%T>(%S, %T.EQ, id)),\n",
                    PREDICATE,
                    entityClass,
                    "id",
                    OP,
                )
                add(")\n")
            }
        }
    }
}
