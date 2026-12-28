package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.constructor
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement

/**
 * Generates `EntClientConfig`, the receiver of the lambda passed to `EntClient(driver) { }`: the three
 * registration blocks and the client-wide defaults.
 */
internal class EntClientConfigGenerator(
    private val packageName: String,
) {
    companion object {
        private val ENTKT_DSL = ClassName("entkt.schema", "EntktDsl")
        private val TRANSACTION_REQUIREMENT = ClassName("entkt.runtime.mutation", "TransactionRequirement")
        private val UPDATE_CONSISTENCY = ClassName("entkt.runtime.mutation", "UpdateConsistency")
        private val RELATIONSHIP_LOCKING = ClassName("entkt.runtime.mutation", "RelationshipLocking")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(): FileSpec {
        val configType = buildConfigClass(
            configClass = classNames.entClientConfig,
            hooksClass = classNames.entClientHooks,
            policiesClass = classNames.entClientPolicies,
            interceptorsClass = classNames.entClientInterceptors,
        )

        return kotlinFile(packageName, requireNotNull(configType.name)) {
            addAnnotation(entktInternalFileOptIn())
            addType(configType)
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
}
