package entkt.codegen.query

import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.STAR
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.objectType
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeJoin
import entkt.codegen.metadata.toTypeName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/** Generates one canonical entity descriptor and one file per typed edge descriptor. */
internal class EntityDescriptorGenerator(
    private val packageName: String,
) {
    companion object {
        private val ENTKT_INTERNAL = ClassName("entkt.query", "EntktInternal")
        private val ENTITY_MAPPING = ClassName("entkt.runtime.entity", "EntityMapping")
        private val ENTITY_DESCRIPTOR = ClassName("entkt.runtime.entity", "EntityDescriptor")
        private val ENTITY_SCHEMA = ClassName("entkt.runtime.driver", "EntitySchema")
        private val DATABASE_ROW = Map::class.asClassName().parameterizedBy(
            String::class.asClassName(),
            Any::class.asClassName().copy(nullable = true),
        )
        private val EDGE_MAPPING = ClassName("entkt.runtime.query", "EdgeMapping")
        private val EDGE_TRAVERSAL = ClassName("entkt.runtime.query", "EdgeTraversal")
        private val TO_ONE_EDGE_MAPPING = ClassName("entkt.runtime.query", "ToOneEdgeMapping")
        private val TO_MANY_EDGE_MAPPING = ClassName("entkt.runtime.query", "ToManyEdgeMapping")
        private val EDGE_STORAGE = ClassName("entkt.runtime.query", "EdgeStorage")
        private val EDGE_STATE = ClassName("entkt.runtime.query", "EdgeState")
    }

    fun generateFileSpecs(schema: EntSchema): List<FileSpec> {
        val resolved = resolveQuerySchema(packageName, schema)
        return buildList {
            add(descriptorFile(resolved.entityDescriptorClass, buildEntityDescriptor(resolved)))
            buildEdgeDescriptors(resolved).forEach { edgeDescriptor ->
                val name = checkNotNull(edgeDescriptor.name)
                add(
                    descriptorFile(
                        ClassName(packageName, name),
                        edgeDescriptor,
                    ),
                )
            }
        }
    }

    private fun descriptorFile(
        descriptorClass: ClassName,
        descriptor: TypeSpec,
    ): FileSpec = kotlinFile(packageName, descriptorClass.simpleName) {
        addAnnotation(
            annotation(ClassName("kotlin", "OptIn")) {
                useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                addMember("%T::class", ClassName("entkt.query", "EntktInternal"))
            },
        )
        addType(descriptor)
    }

    /** Generate the canonical entity descriptor shared by every runtime subsystem. */
    private fun buildEntityDescriptor(resolved: ResolvedQuerySchema): TypeSpec {
        val entityClass = resolved.entityClass
        val edgeType = EDGE_MAPPING.parameterizedBy(entityClass, STAR)
        return objectType(resolved.entityDescriptorClass) {
            addAnnotation(ENTKT_INTERNAL)
            addModifiers(KModifier.INTERNAL)
            addSuperinterface(
                ENTITY_DESCRIPTOR.parameterizedBy(
                    entityClass,
                    resolved.schema.id.type.toTypeName(),
                ),
            )
            property("entityName", String::class.asClassName()) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%S", resolved.entityName)
            }
            property("clientName", String::class.asClassName()) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%S", resolved.schema.clientName)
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
                    if (resolved.edges.isEmpty()) {
                        add("emptyMap()\n")
                    } else {
                        add("mapOf<%T, %T>(\n", String::class, edgeType)
                        indent()
                        for (edge in resolved.edges) {
                            add("%S to %T,\n", edge.name, edge.edgeDescriptorClass)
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

    /** Generate the top-level typed descriptors for this entity's relationships. */
    private fun buildEdgeDescriptors(resolved: ResolvedQuerySchema): List<TypeSpec> =
        resolved.edges.map { buildEdgeDescriptor(resolved, it, it.join) }

    private fun buildEdgeDescriptor(
        resolved: ResolvedQuerySchema,
        edge: ResolvedQueryEdge,
        join: EdgeJoin?,
    ): TypeSpec {
        val sourceClass = resolved.entityClass
        val targetClass = edge.targetClass
        val toOne = edge.edge.kind is EdgeKind.BelongsTo || edge.edge.kind is EdgeKind.HasOne
        val mappingInterface = when {
            join == null -> EDGE_MAPPING
            toOne -> TO_ONE_EDGE_MAPPING
            else -> TO_MANY_EDGE_MAPPING
        }

        return objectType(edge.edgeDescriptorClass) {
            addAnnotation(ENTKT_INTERNAL)
            addModifiers(KModifier.INTERNAL)
            addSuperinterface(mappingInterface.parameterizedBy(sourceClass, targetClass))
            property("name", String::class.asClassName()) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%S", edge.publicName)
            }
            property("storageName", String::class.asClassName()) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%S", edge.name)
            }
            property("source", ENTITY_MAPPING.parameterizedBy(sourceClass)) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%T", resolved.entityDescriptorClass)
            }
            property("target", ENTITY_MAPPING.parameterizedBy(targetClass)) {
                addModifiers(KModifier.OVERRIDE)
                initializer("%T", edge.targetDescriptorClass)
            }
            property(
                "traversal",
                EDGE_TRAVERSAL.parameterizedBy(sourceClass).copy(nullable = true),
            ) {
                addModifiers(KModifier.OVERRIDE)
                initializer(edgeTraversalInitializer(edge, join, sourceClass))
            }
            if (join != null) {
                property(
                    "storageStrategy",
                    EDGE_STORAGE.parameterizedBy(sourceClass, targetClass),
                ) {
                    addModifiers(KModifier.OVERRIDE)
                    initializer(edgeStorageInitializer(resolved, edge, join))
                }
                addFunction(buildAttachFunction(edge, sourceClass, targetClass, toOne))
            }
        }
    }

    private fun edgeTraversalInitializer(
        edge: ResolvedQueryEdge,
        join: EdgeJoin?,
        sourceClass: ClassName,
    ): CodeBlock = when {
        edge.isManyToMany -> CodeBlock.of(
            "%T.ManyToMany<%T>(sourceStorageName = %S, selectedColumn = %S)",
            EDGE_TRAVERSAL,
            sourceClass,
            edge.name,
            join?.sourceColumn ?: "id",
        )

        edge.inverse != null && join != null -> CodeBlock.of(
            "%T.Direct<%T>(inverseStorageName = %S, selectedColumn = %S)",
            EDGE_TRAVERSAL,
            sourceClass,
            edge.inverse.name,
            join.sourceColumn,
        )

        else -> CodeBlock.of("null")
    }

    private fun edgeStorageInitializer(
        resolved: ResolvedQuerySchema,
        edge: ResolvedQueryEdge,
        join: EdgeJoin,
    ): CodeBlock {
        val sourceClass = resolved.entityClass
        val targetClass = edge.targetClass
        return when (edge.edge.kind) {
            is EdgeKind.BelongsTo -> {
                val foreignKey = resolved.edgeFks.singleOrNull { it.columnName == join.sourceColumn }
                    ?: error(
                        "Edge '${edge.publicName}' references source column '${join.sourceColumn}', " +
                            "which has no generated FK property on '${resolved.entityName}'.",
                    )
                CodeBlock.of(
                    "%T.ForeignKeyOnSource<%T, %T, %T>(sourceColumn = %S, targetColumn = %S, sourceForeignKey = { it.%L }, targetKey = { it.id })",
                    EDGE_STORAGE,
                    sourceClass,
                    targetClass,
                    foreignKey.idType.toTypeName(),
                    join.sourceColumn,
                    join.targetColumn,
                    foreignKey.propertyName,
                )
            }

            is EdgeKind.HasOne, is EdgeKind.HasMany -> {
                val foreignKey = edge.targetEdgeFks.singleOrNull { it.columnName == join.targetColumn }
                    ?: error(
                        "Edge '${edge.publicName}' references target column '${join.targetColumn}', " +
                            "which has no generated FK property on '${edge.targetName}'.",
                    )
                CodeBlock.of(
                    "%T.ForeignKeyOnTarget<%T, %T, %T>(sourceColumn = %S, targetColumn = %S, sourceKey = { it.id }, targetForeignKey = { it.%L })",
                    EDGE_STORAGE,
                    sourceClass,
                    targetClass,
                    foreignKey.idType.toTypeName(),
                    join.sourceColumn,
                    join.targetColumn,
                    foreignKey.propertyName,
                )
            }

            is EdgeKind.ManyToMany -> {
                check(join is EdgeJoin.Junction)
                val junctionEntityClass = checkNotNull(edge.junctionEntityClass)
                val junctionDescriptorClass = checkNotNull(edge.junctionDescriptorClass)
                CodeBlock.of(
                    "%T.Junction<%T, %T, %T, %T, %T>(table = %S, sourceColumn = %S, targetColumn = %S, junctionEntity = %T, sourceKey = { it.id }, targetKey = { it.id })",
                    EDGE_STORAGE,
                    sourceClass,
                    targetClass,
                    junctionEntityClass,
                    resolved.schema.id.type.toTypeName(),
                    edge.edge.target.id.type.toTypeName(),
                    join.junctionTable,
                    join.junctionSourceColumn,
                    join.junctionTargetColumn,
                    junctionDescriptorClass,
                )
            }
        }
    }

    private fun buildAttachFunction(
        edge: ResolvedQueryEdge,
        sourceClass: ClassName,
        targetClass: ClassName,
        toOne: Boolean,
    ): FunSpec {
        val targetType = if (toOne) {
            targetClass.copy(nullable = true)
        } else {
            List::class.asClassName().parameterizedBy(targetClass)
        }
        val parameterName = if (toOne) "target" else "targets"
        return function("attach", returnType = sourceClass) {
            addModifiers(KModifier.OVERRIDE)
            parameter("source", sourceClass)
            parameter(parameterName, targetType)
            statement(
                "return source.copy(edges = source.edges.copy(%L = %T.Loaded(%L)))",
                edge.edgePropName,
                EDGE_STATE,
                parameterName,
            )
        }
    }
}
