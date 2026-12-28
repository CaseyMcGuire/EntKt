package entkt.codegen.query

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.STAR
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.objectType
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.toTypeName

/** Generates `${Entity}Descriptor`, the canonical descriptor of an entity that every runtime subsystem shares. */
internal class EntityDescriptorGenerator(
    private val packageName: String,
) {
    companion object {
        private val ENTITY_DESCRIPTOR = ClassName("entkt.runtime.entity", "EntityDescriptor")
        private val ENTITY_SCHEMA = ClassName("entkt.runtime.driver", "EntitySchema")
        private val DATABASE_ROW = Map::class.asClassName().parameterizedBy(
            String::class.asClassName(),
            Any::class.asClassName().copy(nullable = true),
        )
        private val EDGE_MAPPING = ClassName("entkt.runtime.query", "EdgeMapping")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val descriptorClass = classNames.descriptor(entitySpec.entityName)

        return kotlinFile(packageName, descriptorClass.simpleName) {
            addAnnotation(entktInternalFileOptIn())
            addType(buildEntityDescriptor(entitySpec))
        }
    }

    /** Generate the canonical entity descriptor shared by every runtime subsystem. */
    private fun buildEntityDescriptor(entitySpec: EntityGenerationSpec): TypeSpec {
        val entityClass = classNames.entity(entitySpec.entityName)
        val edgeType = EDGE_MAPPING.parameterizedBy(entityClass, STAR)
        return objectType(classNames.descriptor(entitySpec.entityName)) {
            addAnnotation(ENTKT_INTERNAL)
            addModifiers(KModifier.INTERNAL)
            addSuperinterface(
                ENTITY_DESCRIPTOR.parameterizedBy(
                    entityClass,
                    entitySpec.schema.id.type.toTypeName(),
                ),
            )
            property("entityName", String::class.asClassName()) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%S", entitySpec.entityName)
            }
            property("clientName", String::class.asClassName()) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%S", entitySpec.clientName)
            }
            property(
                "entityClass",
                ClassName("kotlin.reflect", "KClass").parameterizedBy(entityClass),
            ) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%T::class", entityClass)
            }
            property("schema", ENTITY_SCHEMA) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%T.SCHEMA", entityClass)
            }
            function("decode", returnType = entityClass) {
                addModifiers(KModifier.OVERRIDE)
                parameter("row", DATABASE_ROW)
                statement("return %T.fromRow(row)", entityClass)
            }
            property(
                "edgesByStorageName",
                Map::class.asClassName().parameterizedBy(String::class.asClassName(), edgeType),
            ) {
                addModifiers(KModifier.OVERRIDE)
                delegate(codeBlock {
                    add("lazy {\n")
                    indent()
                    if (entitySpec.edges.isEmpty()) {
                        add("emptyMap()\n")
                    } else {
                        add("mapOf<%T, %T>(\n", String::class, edgeType)
                        indent()
                        for (edge in entitySpec.edges) {
                            add("%S to %T,\n", edge.name, classNames.edgeDescriptor(edge))
                        }
                        unindent()
                        add(")\n")
                    }
                    unindent()
                    add("}")
                })
            }
        }
    }
}
