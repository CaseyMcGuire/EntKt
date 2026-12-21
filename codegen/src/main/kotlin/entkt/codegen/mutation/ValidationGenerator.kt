package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.entityValidationConfigType

/**
 * Emits per-entity validation infrastructure:
 *
 * - `{Entity}ValidationScope` — binds the runtime registration DSL to the entity's client and item types
 *
 * Unlike privacy, validation has no LOAD operation and its shared rule context
 * does not carry a [ViewerContext] — validation is viewer-agnostic. The
 * CREATE, UPDATE, and DELETE rules consume the same generated lifecycle input
 * types as privacy rules.
 */
internal class ValidationGenerator(
    private val packageName: String,
) {
    companion object {
        private val ENTITY_VALIDATION_SCOPE = ClassName("entkt.runtime.validation", "EntityValidationScope")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        // The shared ValidationRuleContext exposes the stable read-only client,
        // not the full EntClient — validator writes are compile errors,
        // not a documentation convention. Generated evaluators reuse the
        // client's stable validation reader; ValidationRuleContext supplies
        // the explicit PrivacyBypass("validation read") context. The concrete
        // type makes the privacy-bypass read posture visible in helper
        // signatures.
        val clientClass = classNames.readOnlyEntClient
        val configType = entityValidationConfigType(classNames, entityName)
        val scopeClass = classNames.validationScope(entityName)

        val candidateClass = classNames.writeCandidate(entityName)
        val updateInput = classNames.updateRuleInput(entityName)
        val deleteInput = classNames.deleteRuleInput(entityName)

        return kotlinFile(packageName, "${entityName}Validation") {
            addType(
                buildValidationScope(
                    scopeClass,
                    configType,
                    clientClass,
                    candidateClass,
                    updateInput,
                    deleteInput,
                ),
            )
        }
    }

    private fun buildValidationScope(
        scopeClass: ClassName,
        configType: TypeName,
        clientClass: ClassName,
        candidateClass: ClassName,
        updateInput: ClassName,
        deleteInput: ClassName,
    ): TypeSpec {
        return classType(scopeClass) {
            superclass(
                ENTITY_VALIDATION_SCOPE.parameterizedBy(
                    clientClass,
                    candidateClass,
                    updateInput,
                    deleteInput,
                ),
            )
            addSuperclassConstructorParameter("config")
            primaryConstructor {
                addModifiers(KModifier.INTERNAL)
                parameter("config", configType)
            }
        }
    }
}
