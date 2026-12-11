package entkt.codegen.entity

import com.squareup.kotlinpoet.ARRAY
import com.squareup.kotlinpoet.BOOLEAN_ARRAY
import com.squareup.kotlinpoet.BYTE_ARRAY
import com.squareup.kotlinpoet.CHAR_ARRAY
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.DOUBLE_ARRAY
import com.squareup.kotlinpoet.FLOAT_ARRAY
import com.squareup.kotlinpoet.INT_ARRAY
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LONG_ARRAY
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.SHORT_ARRAY
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.joinToCode
import entkt.codegen.apiName
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.resolvedTypeName
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.mutation.FieldPatch
import entkt.schema.EntSchema
import entkt.schema.Field

private val FIELD_PATCH = FieldPatch::class.asClassName()
private val PATCH_TO_REDACTED_STRING = MemberName(FIELD_PATCH.packageName, "toRedactedString", isExtension = true)
private val PRIMITIVE_ARRAY_TYPES = setOf(
    BOOLEAN_ARRAY, BYTE_ARRAY, CHAR_ARRAY, DOUBLE_ARRAY, FLOAT_ARRAY, INT_ARRAY, LONG_ARRAY, SHORT_ARRAY,
)

/** Masks sensitive values in the generated `toString()` and keeps `Unset` and `Set` distinguishable in update patches. */
internal fun TypeSpec.redactSensitiveFieldsInToString(schema: EntSchema): TypeSpec {
    val sensitiveFields = schema.fields()
        .filter { it.sensitive }
        .associateBy { it.apiName }
    val parameters = primaryConstructor?.parameters.orEmpty()
    if (parameters.none { it.name in sensitiveFields }) {
        return this
    }

    val template = parameters.joinToCode(prefix = "$name(", suffix = ")") { parameter ->
        val property = parameter.name
        val sensitiveField = sensitiveFields[property]
        val value = when {
            sensitiveField != null && parameter.type.isPatchOf(sensitiveField) ->
                CodeBlock.of("\${%N.%M()}", parameter, PATCH_TO_REDACTED_STRING)
            sensitiveField != null -> CodeBlock.of("%L", ColumnMetadata.REDACTED_VALUE)
            parameter.type.isArray() -> CodeBlock.of("\${%N.contentToString()}", parameter)
            else -> CodeBlock.of("\$%N", parameter)
        }
        CodeBlock.of("%L=%L", property, value)
    }
    val toString = function("toString", STRING) {
        addModifiers(KModifier.OVERRIDE)
        statement("return %P", template)
    }
    return toBuilder().addFunction(toString).build()
}

private fun TypeName.isArray(): Boolean = when (this) {
    is ClassName -> copy(nullable = false, annotations = emptyList()) in PRIMITIVE_ARRAY_TYPES
    is ParameterizedTypeName -> rawType == ARRAY
    else -> false
}

// A JSON field can itself store a FieldPatch. An update wraps that value in another FieldPatch.
private fun TypeName.isPatchOf(field: Field): Boolean =
    this is ParameterizedTypeName && rawType == FIELD_PATCH &&
        typeArguments.single().copy(nullable = false) == field.resolvedTypeName()
