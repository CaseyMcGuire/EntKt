package entkt.codegen.query

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STAR
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.objectType
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeGenerationSpec
import entkt.codegen.metadata.EdgeJoin
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.toTypeName
import entkt.schema.EdgeKind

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
    private val TO_ONE_EDGE_MAPPING = ClassName("entkt.runtime.query", "ToOneEdgeMapping")
    private val TO_MANY_EDGE_MAPPING = ClassName("entkt.runtime.query", "ToManyEdgeMapping")
    private val EDGE_TRAVERSAL = ClassName("entkt.runtime.query", "EdgeTraversal")
    private val EDGE_STORAGE = ClassName("entkt.runtime.query", "EdgeStorage")
    private val EDGE_STATE = ClassName("entkt.runtime.query", "EdgeState")
  }

  private val classNames = GeneratedClassNames(packageName)

  fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
    val descriptorClass = classNames.descriptor(entitySpec.entityName)

    return kotlinFile(packageName, descriptorClass.simpleName) {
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
      addProperties(entitySpec.edges.map { buildEdgeProperty(entitySpec, it) })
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
              add("%S to %L,\n", edge.name, edge.descriptorPropertyName)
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

  /**
   * The descriptor's `${edge}Edge` property. It is lazy because the descriptors of two entities
   * whose edges lead to each other refer to each other.
   */
  private fun buildEdgeProperty(entitySpec: EntityGenerationSpec, edge: EdgeGenerationSpec): PropertySpec {
    val sourceClass = classNames.entity(entitySpec.entityName)
    val targetClass = classNames.entity(edge.targetName)
    val join = edge.join
    val isToOne = edge.edge.kind is EdgeKind.BelongsTo || edge.edge.kind is EdgeKind.HasOne
    val mappingClass = when {
      join == null -> EDGE_MAPPING
      isToOne -> TO_ONE_EDGE_MAPPING
      else -> TO_MANY_EDGE_MAPPING
    }
    val mappingType = mappingClass.parameterizedBy(sourceClass, targetClass)

    return property(edge.descriptorPropertyName, mappingType) {
      delegate(codeBlock {
        add("lazy {\n")
        indent()
        add("%T(\n", mappingType)
        indent()
        add("name = %S,\n", edge.apiName)
        add("storageName = %S,\n", edge.name)
        add("source = %T,\n", classNames.descriptor(entitySpec.entityName))
        add("target = %T,\n", classNames.descriptor(edge.targetName))
        add("traversal = %L,\n", edgeTraversalInitializer(edge, join, sourceClass))
        if (join != null) {
          add("storageStrategy = %L,\n", edgeStorageInitializer(entitySpec, edge, join))
          add("%L,\n", buildAttachArgument(edge, isToOne))
        }
        unindent()
        add(")\n")
        unindent()
        add("}")
      })
    }
  }

  /** The lambda that returns a copy of the source entity with this edge loaded. */
  private fun buildAttachArgument(edge: EdgeGenerationSpec, isToOne: Boolean): CodeBlock {
    val argumentName = if (isToOne) "attachTarget" else "attachTargets"
    val parameterName = if (isToOne) "target" else "targets"

    return CodeBlock.of(
      "%L = { source, %L -> source.copy(edges = source.edges.copy(%L = %T.Loaded(%L))) }",
      argumentName,
      parameterName,
      edge.apiName,
      EDGE_STATE,
      parameterName,
    )
  }

  private fun edgeTraversalInitializer(
    edge: EdgeGenerationSpec,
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
    entitySpec: EntityGenerationSpec,
    edge: EdgeGenerationSpec,
    join: EdgeJoin,
  ): CodeBlock {
    val sourceClass = classNames.entity(entitySpec.entityName)
    val targetClass = classNames.entity(edge.targetName)
    return when (edge.edge.kind) {
      is EdgeKind.BelongsTo -> {
        val foreignKey = entitySpec.edgeForeignKeys.singleOrNull { it.columnName == join.sourceColumn }
          ?: error(
            "Edge '${edge.apiName}' references source column '${join.sourceColumn}', " +
              "which has no generated FK property on '${entitySpec.entityName}'.",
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
        val foreignKey = edge.targetEdgeForeignKeys.singleOrNull { it.columnName == join.targetColumn }
          ?: error(
            "Edge '${edge.apiName}' references target column '${join.targetColumn}', " +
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
        val junctionEntityName = checkNotNull(edge.junctionEntityName)
        val junctionEntityClass = classNames.entity(junctionEntityName)
        val junctionDescriptorClass = classNames.descriptor(junctionEntityName)
        CodeBlock.of(
          "%T.Junction<%T, %T, %T, %T, %T>(table = %S, sourceColumn = %S, targetColumn = %S, junctionEntity = %T, sourceKey = { it.id }, targetKey = { it.id })",
          EDGE_STORAGE,
          sourceClass,
          targetClass,
          junctionEntityClass,
          entitySpec.schema.id.type.toTypeName(),
          edge.edge.target.id.type.toTypeName(),
          join.junctionTable,
          join.junctionSourceColumn,
          join.junctionTargetColumn,
          junctionDescriptorClass,
        )
      }
    }
  }
}
