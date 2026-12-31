package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.KProperty

class HasManyBuilder<Target : EntSchema> internal constructor(
  @PublishedApi internal val targetClass: KClass<Target>,
) : HasManyHandle<Target>, EdgeBuilderBase() {
  private var comment: String? = null
  private var resolvedTarget: EntSchema? = null

  fun comment(text: String): HasManyBuilder<Target> = apply { comment = text }

  operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): HasManyBuilder<Target> {
    bindDeclaration(property, thisRef)
    return this
  }

  operator fun getValue(thisRef: Any?, property: KProperty<*>): HasManyBuilder<Target> = this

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
      kind = EdgeKind.HasMany,
      comment = comment,
      declarationName = declarationName,
    )
  }
}
