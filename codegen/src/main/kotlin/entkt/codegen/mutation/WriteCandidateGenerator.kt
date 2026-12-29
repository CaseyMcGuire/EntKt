package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import entkt.codegen.entity.redactSensitiveFieldsInToString
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.toTypeName
import entkt.schema.Field

/** Generates `${Entity}WriteCandidate`, the snapshot of an entity's writable fields that write rules receive. */
internal class WriteCandidateGenerator(
    private val packageName: String,
) {
    companion object {
        private val WRITE_CANDIDATE = ClassName("entkt.runtime.mutation", "WriteCandidate")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)
        val candidateClass = classNames.writeCandidate(entityName)

        // Backing FK columns flow through `edgeForeignKeys` so their type/nullability come from the
        // relationship, not the scalar field declaration.
        val fields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys
        val writeCandidateType = buildWriteCandidate(candidateClass, entityClass, fields, edgeForeignKeys)
            .redactSensitiveFieldsInToString(entitySpec.schema)

        return kotlinFile(packageName, requireNotNull(writeCandidateType.name)) {
            // The write candidate implements an interface that requires the opt-in.
            addAnnotation(entktInternalFileOptIn())
            addType(writeCandidateType)
        }
    }

    /** Immutable generated value whose constructor parameters are also properties. */
    private fun immutableValueType(
        type: ClassName,
        members: List<Pair<String, TypeName>>,
    ): TypeSpec = classType(type) {
        if (members.isNotEmpty()) {
            addModifiers(KModifier.DATA)
            primaryConstructor {
                for ((name, memberType) in members) {
                    parameter(name, memberType)
                }
            }
            for ((name, memberType) in members) {
                property(name, memberType) { initializer(name) }
            }
        }
    }

    private fun buildWriteCandidate(
        candidateClass: ClassName,
        entityClass: ClassName,
        fields: List<Field>,
        edgeForeignKeys: List<EdgeForeignKey>,
    ): TypeSpec {
        val members = buildList {
            fields.forEach { field ->
                add(field.apiName to field.resolvedTypeName().copy(nullable = field.nullable))
            }
            edgeForeignKeys.forEach { foreignKey ->
                add(foreignKey.propertyName to foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required))
            }
        }
        return immutableValueType(candidateClass, members).toBuilder()
            .addSuperinterface(WRITE_CANDIDATE.parameterizedBy(entityClass))
            .build()
    }
}
