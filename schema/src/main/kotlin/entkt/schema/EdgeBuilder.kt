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
     * Kotlin `val` name of the schema property this builder is
     * delegated to — the name every generated edge API uses
     * (`Article.writer`, `article.edges.writer`, `queryWriter()`, and
     * the implicit FK API `writerId`).
     *
     * Set by each subclass's `provideDelegate` while the property is
     * constructed. Null for a builder registered but never bound
     * (`val x = belongsTo<T>(...)`), which
     * [EntSchema.findDeclarationProblems] reports.
     *
     * See `docs/02-schema.md#names`.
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
     * Shared binding step for the concrete builders' `provideDelegate`
     * operators. Each subclass declares its own operator pair rather
     * than inheriting one, because [EdgeBuilderBase] has no self-type —
     * returning the concrete type is what keeps `.field(...)`,
     * `.inverse(...)`, `.throughLink(...)`, and `.fk` resolvable on a
     * delegated property.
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

/**
 * An [IndexableColumn] for a synthesized or explicit FK column on a
 * `belongsTo` edge. Carries the declaring schema so [EntSchema.index]
 * can verify same-schema ownership at declaration time.
 */
internal class FkColumn(
    private val edgeBuilder: BelongsToBuilder<*>,
) : IndexableColumn {
    internal val declarationOwner: EntSchema? get() = edgeBuilder.declarationOwner
    override val fieldName: String get() = edgeBuilder.column
}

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
    private var hasUniqueIndex: Boolean = false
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

    /** Adds a unique index on the foreign key column, which makes the relationship one-to-one. */
    fun uniqueIndex(): BelongsToBuilder<Target> = apply { hasUniqueIndex = true }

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
                unique = hasUniqueIndex,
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

/**
 * Write model for an M2M relationship. Picked by the schema author at
 * declaration time via `throughLink(...)` (pure relationship storage,
 * direct edge helpers) or `throughEntity(...)` (junction is a domain
 * entity, mutated through its repo). The generic `.through(...)`
 * marker has been removed — schemas must pick one explicitly.
 *
 * Marked `@PublishedApi internal` so the public inline `throughLink` /
 * `throughEntity` builders can reference the enum entries while
 * keeping the enum out of the published API surface.
 */
@PublishedApi
internal enum class ManyToManyMode { LINK, ENTITY }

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
