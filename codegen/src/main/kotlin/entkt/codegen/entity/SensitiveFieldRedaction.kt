package entkt.codegen.entity

import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.apiName
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeFk
import entkt.runtime.driver.ColumnMetadata
import entkt.schema.Field

internal fun findSensitivePropertyNames(fields: List<Field>, edgeFks: List<EdgeFk>): Set<String> = buildSet {
    for (field in fields) {
        if (field.sensitive) {
            add(field.apiName)
        }
    }
    for (fk in edgeFks) {
        if (fk.sensitive) {
            add(fk.propertyName)
        }
    }
}

internal fun TypeSpec.withRedactedToString(
    sensitivePropertyNames: Set<String>,
    arrayPropertyNames: Set<String> = emptySet(),
): TypeSpec {
    val parameters = primaryConstructor?.parameters.orEmpty()
    if (parameters.none { it.name in sensitivePropertyNames }) {
        return this
    }

    val template = parameters.joinToString(prefix = "$name(", postfix = ")") { parameter ->
        val property = parameter.name
        val value = when (property) {
            in sensitivePropertyNames -> ColumnMetadata.REDACTED_VALUE
            in arrayPropertyNames -> "\${$property.contentToString()}"
            else -> "\$$property"
        }
        "$property=$value"
    }
    val toString = function("toString", STRING) {
        addModifiers(KModifier.OVERRIDE)
        statement("return %P", template)
    }
    return toBuilder().addFunction(toString).build()
}
