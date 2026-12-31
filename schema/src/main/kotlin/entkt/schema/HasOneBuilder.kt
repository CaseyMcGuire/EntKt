package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.KProperty

class HasOneBuilder<Target : EntSchema> internal constructor(
  @PublishedApi internal val targetClass: KClass<Target>,
) : HasOneHandle<Target>, EdgeBuilderBase() {
  private var required: Boolean = false
  private var comment: String? = null
  private var resolvedTarget: EntSchema? = null

  /**
   * Require one related row for every surviving owner at transaction commit.
   * Create the owner and its related row in the same transaction. This is a
   * storage constraint, not a guarantee that a viewer may read the related row.
   */
  fun required(): HasOneBuilder<Target> = apply { required = true }

  fun comment(text: String): HasOneBuilder<Target> = apply { comment = text }

  operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): HasOneBuilder<Target> {
    bindDeclaration(property, thisRef)
    return this
  }

  operator fun getValue(thisRef: Any?, property: KProperty<*>): HasOneBuilder<Target> = this

  override fun findResolutionProblems(
    schemaName: String,
    classToSchema: Map<KClass<out EntSchema>, EntSchema>,
  ): List<String> = listOfNotNull(findMissingSchemaProblem(schemaName, "target", targetClass, classToSchema))

  override fun resolve(classToSchema: Map<KClass<out EntSchema>, EntSchema>) {
    resolvedTarget = classToSchema.getValue(targetClass)
  }

  override fun build(): Edge {
    val target = resolvedTarget
      ?: error("Edge '$edgeName' has not been resolved — call EntSchema.resolveEdges(schemas) first")
    return Edge(
      name = edgeName,
      target = target,
      kind = EdgeKind.HasOne(required = required),
      comment = comment,
      declarationName = declarationName,
    )
  }
}
