package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import entkt.codegen.entity.redactSensitiveFieldsInToString
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.toTypeName
import entkt.schema.Field

/** Generates `${Entity}UpdatePatch`, the fields an update sets, which update rules see as `FieldPatch` values. */
internal class UpdatePatchGenerator(
    private val packageName: String,
) {
    companion object {
        private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val patchClass = classNames.updatePatch(entitySpec.entityName)

        // Backing FK columns flow through `edgeForeignKeys` so their type/nullability come from the
        // relationship, not the scalar field declaration.
        val fields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys
        val updatePatchType = buildUpdatePatch(patchClass, fields, edgeForeignKeys)
            .redactSensitiveFieldsInToString(entitySpec.schema)

        return kotlinFile(packageName, requireNotNull(updatePatchType.name)) {
            addType(updatePatchType)
        }
    }

    /**
     * Per-entity update patch type. Each mutable field and edge FK is a
     * `FieldPatch<T>` defaulting to `Unset`. Immutable fields are excluded
     * because the generated update path never writes them. Privacy and
     * validation rules see both the requested patch (caller/hook intent)
     * and the effective patch (after framework update defaults).
     */
    private fun buildUpdatePatch(
        patchClass: ClassName,
        fields: List<Field>,
        edgeForeignKeys: List<EdgeForeignKey>,
    ): TypeSpec {
        val members = buildList {
            for (field in fields) {
                if (field.immutable) {
                    continue
                }
                val propName = field.apiName
                val valueType = field.resolvedTypeName().copy(nullable = field.nullable)
                val patchType = FIELD_PATCH.parameterizedBy(valueType)
                add(propName to patchType)
            }
            for (foreignKey in edgeForeignKeys) {
                // Immutable FKs can't be patched on update — they're
                // create-only — so omit them from the patch type to mirror
                // the immutable-scalar skip above.
                if (foreignKey.immutable) {
                    continue
                }
                val valueType = foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required)
                val patchType = FIELD_PATCH.parameterizedBy(valueType)
                add(foreignKey.propertyName to patchType)
            }
        }
        if (members.isEmpty()) {
            return classType(patchClass) {}
        }

        return classType(patchClass) {
            addModifiers(KModifier.DATA)
            primaryConstructor {
                for ((name, type) in members) {
                    parameter(name, type) { defaultValue("%T.Unset", FIELD_PATCH) }
                }
            }
            for ((name, type) in members) {
                property(name, type) { initializer(name) }
            }
        }
    }
}
