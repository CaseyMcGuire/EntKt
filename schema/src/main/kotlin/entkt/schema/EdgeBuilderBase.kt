package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.KProperty
import kotlin.reflect.KProperty1

/** Sealed, so every edge builder is one of entkt's own. */
sealed class EdgeBuilderBase(private val storageName: String? = null) {
  /** Relationship identifier, taken verbatim from its delegated Kotlin property. */
  val edgeName: String
    get() = checkNotNull(declarationName) { "Edge must be bound to a Kotlin property with `by`" }

  internal val diagnosticName: String
    get() = declarationName ?: storageName ?: "<unbound>"
  internal var declarationOwner: EntSchema? = null

  /**
   * The name of the `val` this builder is delegated to, which every generated API of the edge uses.
   * Null until the property is bound; [EntSchema.findDeclarationProblems] reports one that never is.
   */
  internal var declarationName: String? = null

  /**
   * Always null in V1 — mixins contribute fields and indexes but not
   * edges. Present so the declaration checks can apply one rule to both
   * builder kinds.
   */
  internal var declarationMixinClass: kotlin.reflect.KClass<*>? = null

  /** True when this builder was bound inside an [EntMixin]. */
  internal val declarationFromMixin: Boolean get() = declarationMixinClass != null

  /**
   * The binding step that each builder's `provideDelegate` runs. Each builder declares its own
   * operator so that it returns its own type.
   */
  protected fun bindDeclaration(property: KProperty<*>, thisRef: Any?) {
    declarationName = bindDeclarationName(
      property = property,
      kind = "Edge",
      storageName = storageName ?: property.name,
      owner = declarationOwner,
      existing = declarationName,
      thisRef = thisRef,
      mixinAllowed = false,
      onMixinBinding = { declarationMixinClass = it },
    )
  }

  /** One line for each reason [resolve] could not resolve this edge among [classToSchema]. */
  internal abstract fun findResolutionProblems(
    schemaName: String,
    classToSchema: Map<KClass<out EntSchema>, EntSchema>,
  ): List<String>

  /** Points this edge at its target in [classToSchema], and at the edges it names there. */
  abstract fun resolve(classToSchema: Map<KClass<out EntSchema>, EntSchema>)
  abstract fun build(): Edge

  /** The problem when [schemaClass], which this edge names in the given [role], is not in [classToSchema]. */
  protected fun findMissingSchemaProblem(
    schemaName: String,
    role: String,
    schemaClass: KClass<out EntSchema>,
    classToSchema: Map<KClass<out EntSchema>, EntSchema>,
  ): String? {
    if (schemaClass in classToSchema) {
      return null
    }

    return "Schema '$schemaName': edge '$diagnosticName': $role schema ${schemaClass.simpleName} " +
      "is not among the schemas"
  }

  /**
   * The problem with reading [property] on [schema] to find the edge this one names as its
   * [referenceName]: it must return an edge that [schema] declares, and declare none itself.
   */
  protected fun <T : EntSchema> findReferenceProblem(
    schemaName: String,
    referenceName: String,
    property: KProperty1<T, *>,
    schema: T,
  ): String? {
    val referenceDescription = "Schema '$schemaName': edge '$diagnosticName': $referenceName reference " +
      "'${property.name}' on ${schema::class.simpleName}"

    val declarationCountBefore = schema.declarationCount
    val referencedEdge = property.get(schema) as EdgeBuilderBase
    if (schema.declarationCount != declarationCountBefore) {
      return "$referenceDescription is a computed getter that created new declarations — " +
        "use a field-backed val instead"
    }
    if (referencedEdge.declarationOwner !== schema) {
      return "$referenceDescription returns an edge that belongs to another schema — " +
        "pass the property that declares the edge on ${schema::class.simpleName}"
    }

    return null
  }
}
