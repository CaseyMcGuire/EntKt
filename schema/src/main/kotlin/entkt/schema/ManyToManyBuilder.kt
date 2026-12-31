package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.KProperty
import kotlin.reflect.KProperty1

class ManyToManyBuilder<Target : EntSchema> internal constructor(
  @PublishedApi internal val targetClass: KClass<Target>,
) : ManyToManyHandle<Target>, EdgeBuilderBase() {
  private var junctionClass: KClass<out EntSchema>? = null
  private var junctionSourceProp: KProperty1<EntSchema, *>? = null
  private var junctionTargetProp: KProperty1<EntSchema, *>? = null
  private var mode: ManyToManyMode? = null
  private var comment: String? = null

  // Set when edges are resolved
  private var resolvedTarget: EntSchema? = null
  private var resolvedThrough: ManyToManyThrough? = null

  /**
   * Declare the relationship as a pure link table. The junction
   * schema is relationship storage: validation requires it to have the
   * link-table shape, and the generated update draft gets a mutator for
   * the edge.
   */
  inline fun <reified Junction : EntSchema> throughLink(
    sourceEdge: KProperty1<Junction, BelongsToHandle<*>>,
    targetEdge: KProperty1<Junction, BelongsToHandle<*>>,
  ): ManyToManyBuilder<Target> = throughInternal(Junction::class, sourceEdge, targetEdge, ManyToManyMode.LINK)

  /**
   * Declare the relationship as a through-entity. The junction is a
   * domain entity; callers mutate it through its generated repo so
   * payload fields, hooks, privacy, and validation apply on the
   * normal builder paths.
   */
  inline fun <reified Junction : EntSchema> throughEntity(
    sourceEdge: KProperty1<Junction, BelongsToHandle<*>>,
    targetEdge: KProperty1<Junction, BelongsToHandle<*>>,
  ): ManyToManyBuilder<Target> = throughInternal(Junction::class, sourceEdge, targetEdge, ManyToManyMode.ENTITY)

  @PublishedApi
  internal fun <Junction : EntSchema> throughInternal(
    junctionClass: KClass<Junction>,
    sourceEdge: KProperty1<Junction, *>,
    targetEdge: KProperty1<Junction, *>,
    mode: ManyToManyMode,
  ): ManyToManyBuilder<Target> = apply {
    check(this.mode == null) {
      "manyToMany edge '$diagnosticName' has both throughLink() and throughEntity() — pick one"
    }
    this.junctionClass = junctionClass
    @Suppress("UNCHECKED_CAST")
    this.junctionSourceProp = sourceEdge as KProperty1<EntSchema, *>
    @Suppress("UNCHECKED_CAST")
    this.junctionTargetProp = targetEdge as KProperty1<EntSchema, *>
    this.mode = mode
  }

  fun comment(text: String): ManyToManyBuilder<Target> = apply { comment = text }

  operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): ManyToManyBuilder<Target> {
    bindDeclaration(property, thisRef)
    return this
  }

  operator fun getValue(thisRef: Any?, property: KProperty<*>): ManyToManyBuilder<Target> = this

  override fun findResolutionProblems(
    schemaName: String,
    classToSchema: Map<KClass<out EntSchema>, EntSchema>,
  ): List<String> {
    val problems = mutableListOf<String>()

    val missingTargetProblem = findMissingSchemaProblem(schemaName, "target", targetClass, classToSchema)
    if (missingTargetProblem != null) {
      problems.add(missingTargetProblem)
    }

    val junctionClass = junctionClass
    if (junctionClass == null) {
      problems.add(
        "Schema '$schemaName': manyToMany edge '$diagnosticName' must declare a write model — call " +
          "either throughLink<Junction>(sourceEdge, targetEdge) (pure relationship storage) or " +
          "throughEntity<Junction>(sourceEdge, targetEdge) (junction is a domain entity)",
      )
      return problems
    }

    val missingJunctionProblem = findMissingSchemaProblem(schemaName, "junction", junctionClass, classToSchema)
    if (missingJunctionProblem != null) {
      problems.add(missingJunctionProblem)
      return problems
    }

    val junction = classToSchema.getValue(junctionClass)
    val sourceEdgeProblem = findReferenceProblem(schemaName, "sourceEdge", junctionSourceProp!!, junction)
    if (sourceEdgeProblem != null) {
      problems.add(sourceEdgeProblem)
    }
    val targetEdgeProblem = findReferenceProblem(schemaName, "targetEdge", junctionTargetProp!!, junction)
    if (targetEdgeProblem != null) {
      problems.add(targetEdgeProblem)
    }

    return problems
  }

  override fun resolve(classToSchema: Map<KClass<out EntSchema>, EntSchema>) {
    val junction = classToSchema.getValue(junctionClass!!)
    val sourceEdge = junctionSourceProp!!.get(junction) as EdgeBuilderBase
    val targetEdge = junctionTargetProp!!.get(junction) as EdgeBuilderBase

    resolvedTarget = classToSchema.getValue(targetClass)
    resolvedThrough = when (mode!!) {
      ManyToManyMode.LINK -> ManyToManyThrough.LinkTable(junction, sourceEdge.edgeName, targetEdge.edgeName)
      ManyToManyMode.ENTITY -> ManyToManyThrough.ThroughEntity(junction, sourceEdge.edgeName, targetEdge.edgeName)
    }
  }

  override fun build(): Edge {
    val target = resolvedTarget
    val through = resolvedThrough
    if (target == null || through == null) {
      error("Edge '$edgeName' has not been resolved — call EntSchema.resolveEdges(schemas) first")
    }

    return Edge(
      name = edgeName,
      target = target,
      kind = EdgeKind.ManyToMany(through),
      comment = comment,
      declarationName = declarationName,
    )
  }
}
