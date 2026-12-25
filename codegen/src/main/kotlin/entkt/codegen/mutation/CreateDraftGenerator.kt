package entkt.codegen.mutation

import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.BOOLEAN
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.getter
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.setter
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.toTypeName
import entkt.codegen.stagingFieldName
import entkt.runtime.driver.IdStrategy
import entkt.schema.Field

/**
 * Generates `${Entity}CreateDraft`, the receiver of a `create { }` block: a settable property for
 * each field and foreign key, with a record of which ones were assigned.
 */
internal class CreateDraftGenerator(
    private val packageName: String,
) {
    companion object {
        private val ENTKT_DSL = ClassName("entkt.schema", "EntktDsl")
        private val CREATE_MUTATION_DRAFT =
            ClassName("entkt.runtime.mutation", "CreateMutationDraft")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val className = classNames.createDraft(entityName).simpleName
        // Backing FK columns are emitted via `edgeForeignKeys` so their generated
        // API name and assignment token come from the relationship. Don't
        // double-emit them as scalar fields.
        val allFields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys

        val entityClass = classNames.entity(entityName)
        val idStrategy = entitySpec.idStrategy
        val idType = entitySpec.schema.id.type.toTypeName()

        val assignedFieldsType = ClassName("entkt.runtime.mutation", "AssignedFields")
        val typeSpec = classType(className) {
            addAnnotation(annotation(ENTKT_DSL))
            addSuperinterface(CREATE_MUTATION_DRAFT.parameterizedBy(entityClass))
            primaryConstructor {
                addAnnotation(ENTKT_INTERNAL)
                if (idStrategy == IdStrategy.EXPLICIT) parameter("id", idType)
            }
            property("assignedFields", assignedFieldsType.parameterizedBy(entityClass)) {
                addModifiers(KModifier.PRIVATE)
                initializer("%T()", assignedFieldsType)
            }
            if (idStrategy == IdStrategy.EXPLICIT) {
                property("id", idType) {
                    addAnnotation(annotation(ENTKT_INTERNAL) {
                        useSiteTarget(AnnotationSpec.UseSiteTarget.PROPERTY)
                    })
                    addModifiers(KModifier.INTERNAL)
                    initializer("id")
                }
            }
            allFields.filterNot { it.nullable }.forEach { field ->
                property(field.apiName.stagingFieldName(), field.resolvedTypeName().copy(nullable = true)) {
                    addModifiers(KModifier.PRIVATE)
                    mutable(true)
                    initializer("null")
                }
            }
            edgeForeignKeys.filter { it.required }.forEach { foreignKey ->
                property(
                    foreignKey.propertyName.stagingFieldName(),
                    foreignKey.idType.toTypeName().copy(nullable = true),
                ) {
                    addModifiers(KModifier.PRIVATE)
                    mutable(true)
                    initializer("null")
                }
            }
            addProperties(allFields.map { buildDraftProperty(entityClass, it) })
            addProperties(edgeForeignKeys.map { buildDraftEdgeForeignKeyProperty(entityClass, it) })
            addFunction(buildIsSetFunction(entityClass))
        }

        return kotlinFile(packageName, className) {
            addAnnotation(entktInternalFileOptIn())
            addType(typeSpec)
        }
    }

    private fun buildDraftProperty(entityClass: ClassName, field: Field): PropertySpec {
        val type = field.resolvedTypeName().copy(nullable = field.nullable)
        return property(field.apiName, type) {
            mutable(true)
            if (field.nullable) {
                initializer("null")
            } else {
                getter {
                    statement(
                        "return checkNotNull(%L) { %S }",
                        field.apiName.stagingFieldName(),
                        "${field.apiName} is not set in this create",
                    )
                }
            }
            setter {
                parameter("value", type)
                statement("%L = value", if (field.nullable) "field" else field.apiName.stagingFieldName())
                statement("assignedFields.mark(%T.%L)", entityClass, field.apiName)
            }
            field.comment?.let { addKdoc("%L", it) }
        }
    }

    private fun buildDraftEdgeForeignKeyProperty(entityClass: ClassName, foreignKey: EdgeForeignKey): PropertySpec {
        val type = foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required)
        return property(foreignKey.propertyName, type) {
            mutable(true)
            if (foreignKey.required) {
                getter {
                    statement(
                        "return checkNotNull(%L) { %S }",
                        foreignKey.propertyName.stagingFieldName(),
                        "${foreignKey.propertyName} is not set in this create",
                    )
                }
            } else {
                initializer("null")
            }
            foreignKey.comment?.let { addKdoc("%L", it) }
            setter {
                parameter("value", type)
                statement(
                    "%L = value",
                    if (foreignKey.required) foreignKey.propertyName.stagingFieldName() else "field",
                )
                statement("assignedFields.mark(%T.%L)", entityClass, foreignKey.propertyName)
            }
        }
    }

    private fun buildIsSetFunction(entityClass: ClassName): FunSpec =
        function("isSet", returnType = BOOLEAN) {
            parameter(
                "column",
                ClassName("entkt.query", "ColumnReference").parameterizedBy(entityClass),
            )
            statement("return column in assignedFields")
        }
}
