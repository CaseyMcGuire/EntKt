package entkt.codegen.mutation

import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import com.squareup.kotlinpoet.BOOLEAN
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.LinkTableEdge
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.toTypeName
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.getter
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.setter
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.stagingFieldName
import entkt.schema.Field

/**
 * Generates `${Entity}UpdateDraft`, the receiver of an `update { }` block: a settable property for
 * each mutable field and foreign key, a mutator for each link-table edge, and a record of which
 * properties were assigned.
 */
internal class UpdateDraftGenerator(
  private val packageName: String,
) {
  companion object {
    private val ENTKT_DSL = ClassName("entkt.schema", "EntktDsl")
    private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
    private val UPDATE_MUTATION_DRAFT =
      ClassName("entkt.runtime.mutation", "UpdateMutationDraft")
    private val LINK_TABLE_EDGE_MUTATOR = ClassName("entkt.runtime.mutation", "LinkTableEdgeMutator")
  }

  private val classNames = GeneratedClassNames(packageName)

  fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
    val entityName = entitySpec.entityName
    val draftClass = classNames.updateDraft(entityName)
    val className = draftClass.simpleName
    // Backing FK columns are emitted via `edgeForeignKeys` so they pick up
    // relationship-FK semantics (non-null type, throw-on-untouched,
    // setter null-reject). Don't double-emit them as scalar fields.
    val allFields = entitySpec.nonForeignKeyFields
    val mutableFields = allFields.filter { !it.immutable }
    // Immutable FKs are create-only — the update draft must not expose a
    // write path for them.
    val edgeForeignKeys = entitySpec.edgeForeignKeys.filter { !it.immutable }

    val entityClass = classNames.entity(entityName)

    // Link-table M2M edges. Each gets a nested mutator
    // class on the update draft. Before-update hook states expose the
    // captured operations through their read-only pendingEdges property.
    val linkTableEdges = entitySpec.linkTableEdges

    val draftType = classType(className) {
      addAnnotation(annotation(ENTKT_DSL))
      addSuperinterface(UPDATE_MUTATION_DRAFT.parameterizedBy(entityClass))
      primaryConstructor {
        addAnnotation(ENTKT_INTERNAL)
      }
      property(
        "dirtyFields",
        ClassName("kotlin.collections", "MutableSet").parameterizedBy(STRING),
      ) {
        addModifiers(KModifier.PRIVATE)
        initializer("mutableSetOf()")
      }
      mutableFields.filterNot { it.nullable }.forEach { field ->
        property(field.apiName.stagingFieldName(), field.resolvedTypeName().copy(nullable = true)) {
          addModifiers(KModifier.PRIVATE)
          mutable(true)
          initializer("null")
        }
      }
      addProperties(mutableFields.map { buildProperty(it) })
      run {
        for (foreignKey in edgeForeignKeys) {
          if (foreignKey.required) {
            addProperty(buildRequiredForeignKeyStagingProperty(foreignKey))
          }
        }
      }
      addProperties(edgeForeignKeys.map { buildEdgeForeignKeyProperty(it) })
      run {
        for (edge in linkTableEdges) {
          addProperty(buildEdgeMutatorProperty(edge))
        }
      }
      addFunction(buildBeforeSaveStateFunction(entityName, mutableFields, edgeForeignKeys))
      addFunction(buildBuildPendingEdgeOpsFunction(entityName, linkTableEdges))
      run {
        if (linkTableEdges.isNotEmpty()) {
          addFunction(buildHasPendingLinkTableM2MOpsFunction(linkTableEdges))
          addFunction(buildHasPendingLinkTableM2MInsertsFunction(linkTableEdges))
        }
      }
    }

    return kotlinFile(packageName, className) {
      addAnnotation(entktInternalFileOptIn())
      addType(draftType)
    }
  }

  private fun buildProperty(field: Field): PropertySpec {
    val prop = field.apiName
    val typeName = field.resolvedTypeName().copy(nullable = field.nullable)
    return property(prop, typeName) {
      mutable(true)
      if (field.nullable) {
        initializer("null")
      }
      // Reading an untouched update field must throw (by contract). The
      // draft has no current-state value before save(); for nullable
      // fields, a default-null getter would also collapse Unset and
      // explicit Set(null) into the same observable value. Before hooks
      // receive immutable states with explicit FieldPatch entries.
      getter {
        statement(
            "if (%S !in dirtyFields) throw IllegalStateException(%S)",
            prop,
            "$prop is not set in this update",
        )
        if (field.nullable) {
          statement("return field")
        } else {
          statement("return checkNotNull(%L)", prop.stagingFieldName())
        }
      }
      setter {
        parameter("value", typeName)
        statement("%L = value", if (field.nullable) "field" else prop.stagingFieldName())
        statement("dirtyFields.add(%S)", prop)
      }
      field.comment?.let { addKdoc("%L", it) }
    }
  }

  private fun buildEdgeForeignKeyProperty(foreignKey: EdgeForeignKey): PropertySpec {
    if (foreignKey.required) {
      // Required FKs:
      //   - public property is non-null typed (by contract "Public Types")
      //   - private nullable staging field holds the value until assigned
      //   - getter throws on untouched read (by contract)
      //   - setter rejects null at entry so Java/platform callers
      //     can't put the builder into a dirty+null state
      val nonNullType = foreignKey.idType.toTypeName().copy(nullable = false)
      val stagingName = foreignKey.propertyName.stagingFieldName()
      return property(foreignKey.propertyName, nonNullType) {
        mutable(true)
        getter {
          statement(
              "if (%S !in dirtyFields) throw IllegalStateException(%S)",
              foreignKey.propertyName,
              "${foreignKey.propertyName} is not set in this update",
            )
          statement(
              "return %L ?: throw IllegalStateException(%S)",
              stagingName,
              "${foreignKey.propertyName} is required",
            )
        }
        setter {
          parameter("value", nonNullType)
          addAnnotation(annotation(Suppress::class.asClassName()) {
            addMember("%S", "SENSELESS_COMPARISON")
          })
          statement(
              "requireNotNull(value) { %S }",
              "${foreignKey.propertyName} is required",
            )
          statement("%L = value", stagingName)
          statement("dirtyFields.add(%S)", foreignKey.propertyName)
        }
        foreignKey.comment?.let { addKdoc("%L", it) }
      }
    }
    val typeName = foreignKey.idType.toTypeName().copy(nullable = true)
    return property(foreignKey.propertyName, typeName) {
      mutable(true)
      initializer("null")
      getter {
        statement(
            "if (%S !in dirtyFields) throw IllegalStateException(%S)",
            foreignKey.propertyName,
            "${foreignKey.propertyName} is not set in this update",
          )
        statement("return field")
      }
      setter {
        parameter("value", typeName)
        statement("field = value")
        statement("dirtyFields.add(%S)", foreignKey.propertyName)
      }
      foreignKey.comment?.let { addKdoc("%L", it) }
    }
  }

  private fun buildRequiredForeignKeyStagingProperty(foreignKey: EdgeForeignKey): PropertySpec {
    val nullableType = foreignKey.idType.toTypeName().copy(nullable = true)
    return property(foreignKey.propertyName.stagingFieldName(), nullableType) {
      addModifiers(KModifier.PRIVATE)
      mutable(true)
      initializer("null")
    }
  }

  /** Lower the caller's mutable draft into the first immutable hook state. */
  private fun buildBeforeSaveStateFunction(
    entityName: String,
    mutableFields: List<Field>,
    edgeForeignKeys: List<EdgeForeignKey>,
  ): FunSpec {
    val stateClass = classNames.beforeSaveState(entityName)
    return function("buildBeforeSaveStateForInternalUse", stateClass) {
      addAnnotation(ENTKT_INTERNAL)
      addModifiers(KModifier.INTERNAL)
      addCode(codeBlock {
        add("return %T(\n", stateClass)
        indent()
        mutableFields.forEach { field ->
          add(
            "%L = if (%S in dirtyFields) %T.Set(this.%L) else %T.Unset,\n",
            field.apiName,
            field.apiName,
            FIELD_PATCH,
            field.apiName,
            FIELD_PATCH,
          )
        }
        edgeForeignKeys.forEach { foreignKey ->
          add(
            "%L = if (%S in dirtyFields) %T.Set(this.%L) else %T.Unset,\n",
            foreignKey.propertyName,
            foreignKey.propertyName,
            FIELD_PATCH,
            foreignKey.propertyName,
            FIELD_PATCH,
          )
        }
        unindent()
        add(")\n")
      })
    }
  }

  /** The draft's `val ${edge}: LinkTableEdgeMutator<TargetId>`, which callers use as `tags.add(tagId)`. */
  private fun buildEdgeMutatorProperty(edge: LinkTableEdge): PropertySpec {
    val mutatorType = LINK_TABLE_EDGE_MUTATOR.parameterizedBy(edge.targetIdTypeName)

    return property(edge.mutatorPropertyName, mutatorType) {
      initializer("%T(%S)", LINK_TABLE_EDGE_MUTATOR, edge.mutatorPropertyName)
    }
  }

  /**
   * Build `hasPendingLinkTableM2MOpsForInternalUse()`. ORs each
   * edge mutator's `hasOpsForInternalUse()` flag — reported to the
   * runtime relationship requirements. Generated only when the schema has at
   * least one link-table M2M edge.
   */
  private fun buildHasPendingLinkTableM2MOpsFunction(
    linkTableEdges: List<LinkTableEdge>,
  ): FunSpec {
    // linkTableEdges is non-empty (caller-side guard).
    val expr = linkTableEdges.joinToString(" || ") { edge ->
      "this.${edge.mutatorPropertyName}.hasOpsForInternalUse()"
    }
    return function("hasPendingLinkTableM2MOpsForInternalUse", BOOLEAN) {
      addAnnotation(ENTKT_INTERNAL)
      addModifiers(KModifier.INTERNAL)
      statement("return %L", expr)
    }
  }

  /**
   * `hasPendingLinkTableM2MInsertsForInternalUse()`: whether any edge has a pending `add` or `set`.
   * The runtime then requires a driver with `supportsInsertIgnore`. A save that only removes does
   * not need it.
   */
  private fun buildHasPendingLinkTableM2MInsertsFunction(
    linkTableEdges: List<LinkTableEdge>,
  ): FunSpec {
    // linkTableEdges is non-empty (caller-side guard).
    val expr = linkTableEdges.joinToString(" || ") { edge ->
      "this.${edge.mutatorPropertyName}.hasInsertsForInternalUse()"
    }
    return function("hasPendingLinkTableM2MInsertsForInternalUse", BOOLEAN) {
      addAnnotation(ENTKT_INTERNAL)
      addModifiers(KModifier.INTERNAL)
      statement("return %L", expr)
    }
  }

  /**
   * `buildPendingEdgeOpsForInternalUse()`, which copies each edge mutator's requested calls into
   * the `${Schema}PendingEdgeOps` that hooks read as `state.pendingEdges`. Each mutator's
   * `snapshotOpsForInternalUse()` removes duplicates.
   */
  private fun buildBuildPendingEdgeOpsFunction(
    entityName: String,
    linkTableEdges: List<LinkTableEdge>,
  ): FunSpec {
    val pendingEdgeOpsClass = classNames.pendingEdgeOps(entityName)
    if (linkTableEdges.isEmpty()) {
      return function("buildPendingEdgeOpsForInternalUse", pendingEdgeOpsClass) {
        addAnnotation(ENTKT_INTERNAL)
        addModifiers(KModifier.INTERNAL)
        statement("return %T()", pendingEdgeOpsClass)
      }
    }

    val body = codeBlock {
      add("return %T(\n", pendingEdgeOpsClass)
      for (edge in linkTableEdges) {
        val prop = edge.mutatorPropertyName
        add("  %L = this.%L.snapshotOpsForInternalUse(),\n", prop, prop)
      }
      add(")\n")
    }
    return function("buildPendingEdgeOpsForInternalUse", pendingEdgeOpsClass) {
      addAnnotation(ENTKT_INTERNAL)
      addModifiers(KModifier.INTERNAL)
      addCode(body)
    }
  }
}
