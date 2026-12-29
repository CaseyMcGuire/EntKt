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
import entkt.codegen.metadata.entityPrivacyConfigType

/**
 * Generates `${Entity}PrivacyScope`, which binds the runtime registration DSL to the viewer type, the client,
 * and the lifecycle item types.
 *
 * CREATE, UPDATE, and DELETE rules share the lifecycle inputs emitted by
 * `UpdateRuleInputGenerator` and `DeleteRuleInputGenerator` with validation rules.
 */
internal class PrivacyScopeGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val ENTITY_PRIVACY_SCOPE = ClassName("entkt.runtime.privacy", "EntityPrivacyScope")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)
        // Privacy rule contexts get the stable read-only client plus the caller's explicit
        // viewerContext — rule writes are compile errors, and nested rule reads
        // pass that context to their terminals. The concrete type makes the
        // viewer-scoped read posture visible in helper signatures.
        val readClientClass = classNames.readOnlyEntClient
        val configType = entityPrivacyConfigType(classNames, entityName, viewer)
        val privacyScopeClass = classNames.privacyScope(entityName)
        val candidateClass = classNames.writeCandidate(entityName)

        // Operation input class names. The runtime PrivacyRuleContext holds
        // privacy/client state once for the whole evaluation phase.
        val updateInput = classNames.updateRuleInput(entityName)
        val deleteInput = classNames.deleteRuleInput(entityName)
        val privacyScopeType = buildPrivacyScope(
            privacyScopeClass,
            configType,
            readClientClass,
            entityClass,
            candidateClass,
            updateInput,
            deleteInput,
        )

        return kotlinFile(packageName, requireNotNull(privacyScopeType.name)) {
            addType(privacyScopeType)
        }
    }

    private fun buildPrivacyScope(
        scopeClass: ClassName,
        configType: TypeName,
        readClientClass: ClassName,
        entityClass: ClassName,
        candidateClass: ClassName,
        updateInput: ClassName,
        deleteInput: ClassName,
    ): TypeSpec {
        return classType(scopeClass) {
            superclass(
                ENTITY_PRIVACY_SCOPE.parameterizedBy(
                    viewer,
                    readClientClass,
                    entityClass,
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
