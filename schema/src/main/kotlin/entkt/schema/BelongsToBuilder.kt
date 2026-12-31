package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.KProperty
import kotlin.reflect.KProperty1

class BelongsToBuilder<Target : EntSchema> internal constructor(
  val column: String,
  @PublishedApi internal val targetClass: KClass<Target>,
  private val constraintName: String? = null,
) : BelongsToHandle<Target>, EdgeBuilderBase(column) {

  /**
   * An [IndexableColumn] for the FK column backing this edge.
   * Use this to reference the FK in `index(...)` declarations:
   *
   * ```kotlin
   * val author by belongsTo<User>("author_id")
   * val byAuthor = index("idx_author", author.fk)
   * ```
   */
  val fk: IndexableColumn = FkColumn(this)

  private var required: Boolean = true
  private var columnUniqueIndex: ColumnUniqueIndex? = null
  private var immutable: Boolean = false
  @PublishedApi internal var explicitFieldHandle: FieldHandle<*>? = null
  private var onDelete: OnDelete? = null
  private var onUpdate: OnUpdate? = null
  private var inverseRef: KProperty1<Target, *>? = null
  private var comment: String? = null

  // Set when edges are resolved
  private var resolvedTarget: EntSchema? = null
  private var resolvedRef: String? = null

  fun nullable(): BelongsToBuilder<Target> = apply { required = false }

  /**
   * Adds a unique index on the foreign key column, which makes the relationship one-to-one. [name]
   * overrides the default index name, `idx_<table>_<column>_unique`.
   */
  fun uniqueIndex(name: String? = null): BelongsToBuilder<Target> = apply {
    columnUniqueIndex = ColumnUniqueIndex(name)
  }

  /**
   * Allow assigning this relationship's FK only during creation. Generated update drafts,
   * patches, and update hook setters omit it, just as for an immutable scalar field.
   * With [field], either this modifier or an immutable backing field makes the FK immutable.
   * This does not add a database constraint or change the [onDelete] action.
   */
  fun immutable(): BelongsToBuilder<Target> = apply { immutable = true }

  /** Reuse a scalar field whose storage name matches this relationship's declared FK column. */
  fun field(handle: FieldHandle<*>): BelongsToBuilder<Target> = apply {
    val fieldOwner = (handle as? FieldBuilder<*, *>)?.declarationOwner
    if (fieldOwner != null && declarationOwner != null && fieldOwner !== declarationOwner) {
      error(
        "belongsTo('$column').field() references '${handle.fieldName}' which belongs to schema " +
          "'${fieldOwner::class.simpleName}', not '${declarationOwner!!::class.simpleName}'"
      )
    }
    require(handle.fieldName == column) {
      "belongsTo('$column').field() references column '${handle.fieldName}', but the relationship " +
        "declares FK column '$column'. Use the backing field's exact column name in belongsTo()."
    }
    explicitFieldHandle = handle
  }
  /** Sets the FK's `ON DELETE` action, which applies when the referenced row is deleted. */
  fun onDelete(action: OnDelete): BelongsToBuilder<Target> = apply { onDelete = action }

  /** Sets the FK's `ON UPDATE` action, which applies when the referenced row's key changes. */
  fun onUpdate(action: OnUpdate): BelongsToBuilder<Target> = apply { onUpdate = action }

  fun comment(text: String): BelongsToBuilder<Target> = apply { comment = text }

  fun inverse(prop: KProperty1<Target, HasManyHandle<*>>): BelongsToBuilder<Target> = apply { inverseRef = prop }

  @JvmName("inverseHasOne")
  fun inverse(prop: KProperty1<Target, HasOneHandle<*>>): BelongsToBuilder<Target> = apply { inverseRef = prop }

  operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): BelongsToBuilder<Target> {
    bindDeclaration(property, thisRef)
    return this
  }

  operator fun getValue(thisRef: Any?, property: KProperty<*>): BelongsToBuilder<Target> = this

  override fun findResolutionProblems(
    schemaName: String,
    classToSchema: Map<KClass<out EntSchema>, EntSchema>,
  ): List<String> {
    val missingTargetProblem = findMissingSchemaProblem(schemaName, "target", targetClass, classToSchema)
    if (missingTargetProblem != null) {
      return listOf(missingTargetProblem)
    }

    val inverseProperty = inverseRef ?: return emptyList()
    @Suppress("UNCHECKED_CAST")
    val target = classToSchema.getValue(targetClass) as Target
    val inverseProblem = findReferenceProblem(schemaName, "inverse()", inverseProperty, target)

    return listOfNotNull(inverseProblem)
  }

  override fun resolve(classToSchema: Map<KClass<out EntSchema>, EntSchema>) {
    @Suppress("UNCHECKED_CAST")
    val target = classToSchema.getValue(targetClass) as Target
    resolvedTarget = target

    val inverseProperty = inverseRef ?: return
    val inverseEdge = inverseProperty.get(target) as EdgeBuilderBase
    resolvedRef = inverseEdge.edgeName
  }

  override fun build(): Edge {
    val target = resolvedTarget
      ?: error("Edge '$edgeName' has not been resolved — call EntSchema.resolveEdges(schemas) first")
    return Edge(
      name = edgeName,
      target = target,
      kind = EdgeKind.BelongsTo(
        column = column,
        required = required,
        uniqueIndex = columnUniqueIndex,
        field = explicitFieldHandle?.fieldName,
        onDelete = onDelete,
        onUpdate = onUpdate,
        immutable = immutable,
        constraintName = constraintName,
      ),
      ref = resolvedRef,
      comment = comment,
      declarationName = declarationName,
    )
  }
}
