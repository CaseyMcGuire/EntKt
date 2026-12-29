package entkt.codegen.client

import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EntityGenerationSpec

/**
 * Generates `ReadOnlyEntClientImpl`, the implementation of `ReadOnlyEntClient`.
 *
 * Queries and index stages constructed through the read repos receive the
 * `ReadOnlyEntClientImpl` as their `EntReadRuntime`, never an `EntClient`
 * — no rule-reachable object holds a full client, even privately.
 *
 * Construction is framework-internal: each `EntClient` constructs one stable
 * implementation, and transaction clients construct one over their transaction
 * driver. The implementation constructor carries
 * `@EntktInternal internal`; that is a deliberate-use gate, not a security
 * boundary — see the marker's KDoc.
 */
internal class ReadClientImplGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val ENT_INTERCEPTORS_CONFIG = ClassName("entkt.runtime.query", "EntInterceptorsConfig")
        private val CLIENT_TRANSACTION_BINDING = ClassName("entkt.runtime.result", "ClientTransactionBinding")
    }

    private val classNames = GeneratedClassNames(packageName)

    /**
     * The constructor takes one host per entity in the order of [entitySpecsInDependencyOrder], the order
     * in which `EntClient` passes its repositories.
     */
    fun generateFileSpec(entitySpecsInDependencyOrder: List<EntityGenerationSpec>): FileSpec {
        val clientImplType = buildClientImpl(entitySpecsInDependencyOrder)

        return kotlinFile(packageName, requireNotNull(clientImplType.name)) {
            addType(clientImplType)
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
}
