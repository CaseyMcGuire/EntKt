package entkt.codegen.metadata

import com.squareup.kotlinpoet.TypeName
import entkt.codegen.apiName
import entkt.codegen.columnName
import entkt.schema.ColumnStorage
import entkt.schema.EntSchema
import entkt.schema.FieldType

/**
 * What the generators need to generate index helpers for one column:
 * its physical [columnName], the generated column-ref [propertyName]
 * (which is also the helper method name), the non-null parameter
 * [paramType], whether it admits range blocks ([ordered]), whether it
 * is generally helper-eligible ([equalityEligible]), and [nullable] (used
 * to gate unique terminals).
 *
 * Names mirror the entity companion column refs exactly: `id` → `id`,
 * scalar fields → `field.apiName`, FK columns →
 * `EdgeForeignKey.propertyName` (implicit `${camel(edge)}Id`, field-backed = the
 * captured declaration name). See [allOf].
 */
internal data class IndexColumnGenerationSpec(
    val columnName: String,
    val propertyName: String,
    val paramType: TypeName,
    val ordered: Boolean,
    val equalityEligible: Boolean,
    val nullable: Boolean,
) {
    companion object {
        /**
         * Property names that, if used verbatim as the equality value parameter,
         * would shadow a stage member or force a backtick-escaped soft keyword.
         * Such columns get a `${propertyName}Value` parameter instead.
         */
        private val RESERVED_PARAMETER_NAMES = setOf("driver", "client", "predicates", "value")

        /**
         * Builds one [IndexColumnGenerationSpec] for each column of [schema]'s table: `id`, then
         * [EntSchema.nonForeignKeyFields], then [EdgeForeignKey.allOf], so the property names line up
         * 1:1 with the entity companion column refs (and so field-backed FK columns use their
         * declaration name, never the column).
         */
        fun allOf(schema: EntSchema): List<IndexColumnGenerationSpec> {
            val idType = schema.id.type
            val idColumn = IndexColumnGenerationSpec(
                columnName = "id",
                propertyName = "id",
                paramType = idType.toTypeName(),
                ordered = isOrdered(idType),
                equalityEligible = isEqualityEligible(idType, null),
                nullable = false,
            )

            val fieldColumns = schema.nonForeignKeyFields().map { field ->
                IndexColumnGenerationSpec(
                    columnName = field.columnName,
                    propertyName = field.apiName,
                    paramType = field.resolvedTypeName(),
                    ordered = isOrdered(field.type),
                    equalityEligible = isEqualityEligible(field.type, field.storage),
                    nullable = field.nullable,
                )
            }

            val foreignKeyColumns = EdgeForeignKey.allOf(schema).map { foreignKey ->
                IndexColumnGenerationSpec(
                    columnName = foreignKey.columnName,
                    propertyName = foreignKey.propertyName,
                    paramType = foreignKey.idType.toTypeName(),
                    ordered = isOrdered(foreignKey.idType),
                    equalityEligible = isEqualityEligible(foreignKey.idType, null),
                    nullable = !foreignKey.required,
                )
            }

            return listOf(idColumn) + fieldColumns + foreignKeyColumns
        }

        /** A column type is range-eligible when it maps to an ordered query column (gt/gte/lt/lte). */
        private fun isOrdered(type: FieldType): Boolean = when (type) {
            FieldType.STRING,
            FieldType.INT, FieldType.LONG, FieldType.FLOAT, FieldType.DOUBLE,
            FieldType.INSTANT, FieldType.DATE, FieldType.UUID -> true
            else -> false
        }

        /**
         * A column is equality-helper eligible unless it is a btree-incompatible
         * type. Mirrors the RFC's exclusion list: typed JSON, pgvector, BYTES,
         * and any column with native `ColumnStorage.Native`.
         */
        private fun isEqualityEligible(type: FieldType, storage: ColumnStorage?): Boolean {
            if (storage is ColumnStorage.Native) return false
            return when (type) {
                FieldType.JSON, FieldType.PGVECTOR, FieldType.BYTES -> false
                else -> true
            }
        }
    }

    /**
     * The non-null value-parameter name for an equality helper. Echoes the
     * column-ref property name (matching the RFC's `authorId(authorId)` shape)
     * unless that would shadow a stage member or be a soft keyword, in which
     * case it is suffixed. Shared by the generator and the schema-printer path
     * rendering so they never diverge.
     */
    val valueParameterName: String
        get() = if (propertyName in RESERVED_PARAMETER_NAMES) {
            "${propertyName}Value"
        } else {
            propertyName
        }
}
