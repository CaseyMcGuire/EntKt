package entkt.codegen.metadata

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import entkt.codegen.GeneratedClassNames

internal val ENTITY_PRIVACY_CONFIG = ClassName("entkt.runtime.privacy", "EntityPrivacyConfig")
internal val ENTITY_VALIDATION_CONFIG = ClassName("entkt.runtime.validation", "EntityValidationConfig")

/** The runtime privacy configuration with one entity's viewer, client and item types bound. */
internal fun entityPrivacyConfigType(
    classNames: GeneratedClassNames,
    entityName: String,
    viewer: ClassName,
): TypeName =
    ENTITY_PRIVACY_CONFIG.parameterizedBy(
        viewer,
        classNames.readOnlyEntClient,
        classNames.entity(entityName),
        classNames.writeCandidate(entityName),
        classNames.updateRuleInput(entityName),
        classNames.deleteRuleInput(entityName),
    )

/** The runtime validation configuration with one entity's client and item types bound. */
internal fun entityValidationConfigType(classNames: GeneratedClassNames, entityName: String): TypeName =
    ENTITY_VALIDATION_CONFIG.parameterizedBy(
        classNames.readOnlyEntClient,
        classNames.writeCandidate(entityName),
        classNames.updateRuleInput(entityName),
        classNames.deleteRuleInput(entityName),
    )
