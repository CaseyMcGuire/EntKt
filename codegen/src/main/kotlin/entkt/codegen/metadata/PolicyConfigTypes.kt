package entkt.codegen.metadata

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName

internal val ENTITY_PRIVACY_CONFIG = ClassName("entkt.runtime.privacy", "EntityPrivacyConfig")
internal val ENTITY_VALIDATION_CONFIG = ClassName("entkt.runtime.validation", "EntityValidationConfig")

/** The runtime privacy configuration with one entity's viewer, client and item types bound. */
internal fun entityPrivacyConfigType(packageName: String, schemaName: String, viewer: ClassName): TypeName =
    ENTITY_PRIVACY_CONFIG.parameterizedBy(
        viewer,
        ClassName(packageName, "ReadOnlyEntClient"),
        ClassName(packageName, schemaName),
        ClassName(packageName, "${schemaName}WriteCandidate"),
        ClassName(packageName, "${schemaName}UpdateRuleInput"),
        ClassName(packageName, "${schemaName}DeleteRuleInput"),
    )

/** The runtime validation configuration with one entity's client and item types bound. */
internal fun entityValidationConfigType(packageName: String, schemaName: String): TypeName =
    ENTITY_VALIDATION_CONFIG.parameterizedBy(
        ClassName(packageName, "ReadOnlyEntClient"),
        ClassName(packageName, "${schemaName}WriteCandidate"),
        ClassName(packageName, "${schemaName}UpdateRuleInput"),
        ClassName(packageName, "${schemaName}DeleteRuleInput"),
    )
