package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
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
import entkt.codegen.metadata.ENTITY_PRIVACY_CONFIG
import entkt.codegen.metadata.ENTITY_VALIDATION_CONFIG
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.entityPrivacyConfigType
import entkt.codegen.metadata.entityValidationConfigType

/**
 * Generates `EntClientPolicies`, the receiver of the client configuration's `policies { }` block: one
 * policy registration per entity.
 */
internal class EntClientPoliciesGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val ENTKT_DSL = ClassName("entkt.schema", "EntktDsl")
        private val ENTITY_POLICY = ClassName("entkt.runtime.privacy", "EntityPolicy")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpecs: List<EntityGenerationSpec>): FileSpec {
        val policiesType = buildPoliciesClass(classNames.entClientPolicies, entitySpecs)

        return kotlinFile(packageName, requireNotNull(policiesType.name)) {
            addAnnotation(entktInternalFileOptIn())
            addType(policiesType)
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
}
