package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.KProperty
import kotlin.reflect.KProperty1

/**
 * Call [prop].get([target]) while guarding against computed-getter
 * properties that register new declarations as a side effect.
 *
 * Two failure modes exist depending on finalization order:
 * - If [target] is already finalized, the getter's attempt to register
 *   a declaration throws [IllegalStateException] from `checkNotFinalized()`.
 *   We catch that and re-throw with a clear "computed getter" message.
 * - If [target] is not yet finalized, the getter silently registers a
 *   new declaration. We detect this via [EntSchema.declarationCount].
 */
private fun <T : EntSchema> resolvePropertySafely(
    prop: KProperty1<T, *>,
    target: T,
    edgeName: String,
    context: String,
): Any? {
    val countBefore = target.declarationCount
    val result = try {
        prop.get(target)
    } catch (e: IllegalStateException) {
        error(
            "Edge '$edgeName': $context reference '${prop.name}' on " +
                "${target::class.simpleName} is a computed getter that created new " +
                "declarations — use a field-backed val instead",
        )
    }
    if (target.declarationCount != countBefore) {
        error(
            "Edge '$edgeName': $context reference '${prop.name}' on " +
                "${target::class.simpleName} is a computed getter that created new " +
                "declarations — use a field-backed val instead",
        )
    }
    return result
}

abstract class EdgeBuilderBase(private val storageName: String? = null) {
    /** Relationship identifier, taken verbatim from its delegated Kotlin property. */
    val edgeName: String
        get() = checkNotNull(declarationName) { "Edge must be bound to a Kotlin property with `by`" }

    internal val diagnosticName: String
        get() = declarationName ?: storageName ?: "<unbound>"
    internal var frozen: Boolean = false
    internal var declarationOwner: EntSchema? = null

    /**
     * Kotlin `val` name of the schema property this builder is
     * delegated to — the name every generated edge API uses
     * (`Article.writer`, `article.edges.writer`, `queryWriter()`, and
     * the implicit FK API `writerId`).
     *
     * Set by each subclass's `provideDelegate` while the property is
     * constructed. Null for a builder registered but never bound
     * (`val x = belongsTo<T>(...)`), which schema finalization rejects.
     *
     * See `docs/02-schema.md#names`.
     */
    internal var declarationName: String? = null

    /**
     * Always null in V1 — mixins contribute fields and indexes but not
     * edges. Present so finalization can apply one rule to both builder
     * kinds.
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

    protected fun checkNotFrozen() {
        check(!frozen) { "Edge '$diagnosticName' cannot be modified after schema finalization" }
    }

    abstract fun resolve(registry: Map<KClass<out EntSchema>, EntSchema>, owner: KClass<out EntSchema>)
    abstract fun build(): Edge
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

    // Resolved during finalize
    private var resolvedTarget: EntSchema? = null
    private var resolvedRef: String? = null

    fun nullable(): BelongsToBuilder<Target> = apply { checkNotFrozen(); required = false }

    /** Adds a unique index on the foreign key column, which makes the relationship one-to-one. */
    fun uniqueIndex(): BelongsToBuilder<Target> = apply { checkNotFrozen(); hasUniqueIndex = true }

    /**
     * Allow assigning this relationship's FK only during creation. Generated update drafts,
     * patches, and update hook setters omit it, just as for an immutable scalar field.
     * With [field], either this modifier or an immutable backing field makes the FK immutable.
     * This does not add a database constraint or change the [onDelete] action.
     */
    fun immutable(): BelongsToBuilder<Target> = apply { checkNotFrozen(); immutable = true }

    /** Reuse a scalar field whose storage name matches this relationship's declared FK column. */
    fun field(handle: FieldHandle<*>): BelongsToBuilder<Target> = apply {
        checkNotFrozen()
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
    fun onDelete(action: OnDelete): BelongsToBuilder<Target> = apply { checkNotFrozen(); onDelete = action }

    /** Sets the FK's `ON UPDATE` action, which applies when the referenced row's key changes. */
    fun onUpdate(action: OnUpdate): BelongsToBuilder<Target> = apply { checkNotFrozen(); onUpdate = action }

    fun comment(text: String): BelongsToBuilder<Target> = apply { checkNotFrozen(); comment = text }

    fun inverse(prop: KProperty1<Target, HasManyHandle<*>>): BelongsToBuilder<Target> = apply {
        checkNotFrozen(); inverseRef = prop
    }

    @JvmName("inverseHasOne")
    fun inverse(prop: KProperty1<Target, HasOneHandle<*>>): BelongsToBuilder<Target> = apply {
        checkNotFrozen(); inverseRef = prop
    }

    operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): BelongsToBuilder<Target> {
        bindDeclaration(property, thisRef)
        return this
    }

    operator fun getValue(thisRef: Any?, property: KProperty<*>): BelongsToBuilder<Target> = this

    override fun resolve(registry: Map<KClass<out EntSchema>, EntSchema>, owner: KClass<out EntSchema>) {
        resolvedTarget = registry[targetClass]
            ?: error("Edge '$edgeName': target schema ${targetClass.simpleName} not found in registry")

        inverseRef?.let { prop ->
            @Suppress("UNCHECKED_CAST")
            val targetInstance = resolvedTarget as Target
            val handle = resolvePropertySafely(prop, targetInstance, edgeName, "inverse()")
            val inverseBuilder = handle as? EdgeBuilderBase
                ?: error("Edge '$edgeName': inverse() reference does not resolve to an edge declaration")

            // Validate that the inverse edge targets back to the owning schema
            val inverseTargetClass = when (inverseBuilder) {
                is HasManyBuilder<*> -> inverseBuilder.targetClass
                is HasOneBuilder<*> -> inverseBuilder.targetClass
                else -> error(
                    "Edge '$edgeName': inverse() must reference a hasMany or hasOne edge, " +
                        "got ${inverseBuilder::class.simpleName}"
                )
            }
            if (inverseTargetClass != owner) {
                error(
                    "Edge '$edgeName': inverse edge '${inverseBuilder.edgeName}' targets " +
                        "${(inverseTargetClass as KClass<*>).simpleName}, not the owning schema " +
                        "${owner.simpleName}"
                )
            }

            // Validate cardinality agreement between belongsTo and its inverse
            if (inverseBuilder is HasOneBuilder<*> && !hasUniqueIndex) {
                error(
                    "Edge '$edgeName': inverse edge '${inverseBuilder.edgeName}' is hasOne, " +
                        "so this belongsTo must have .uniqueIndex()"
                )
            }
            if (inverseBuilder is HasManyBuilder<*> && hasUniqueIndex) {
                error(
                    "Edge '$edgeName': belongsTo has .uniqueIndex() but inverse edge " +
                        "'${inverseBuilder.edgeName}' is hasMany — use hasOne on the inverse " +
                        "or remove .uniqueIndex() from the belongsTo"
                )
            }

            resolvedRef = inverseBuilder.edgeName
        }
    }

    override fun build(): Edge {
        val target = resolvedTarget
            ?: error("Edge '$edgeName' has not been finalized — call schema.finalize() first")
        if (onDelete == OnDelete.SET_NULL && required) {
            error(
                "onDelete SET_NULL is incompatible with required edges — " +
                    "edge '$edgeName' cannot be both required (NOT NULL) and SET_NULL on delete",
            )
        }
        if (onUpdate == OnUpdate.SET_NULL && required) {
            error(
                "onUpdate SET_NULL is incompatible with required edges — " +
                    "edge '$edgeName' cannot be both required (NOT NULL) and SET_NULL on update",
            )
        }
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

    fun comment(text: String): HasManyBuilder<Target> = apply { checkNotFrozen(); comment = text }

    operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): HasManyBuilder<Target> {
        bindDeclaration(property, thisRef)
        return this
    }

    operator fun getValue(thisRef: Any?, property: KProperty<*>): HasManyBuilder<Target> = this

    override fun resolve(registry: Map<KClass<out EntSchema>, EntSchema>, owner: KClass<out EntSchema>) {
        resolvedTarget = registry[targetClass]
            ?: error("Edge '$edgeName': target schema ${targetClass.simpleName} not found in registry")
    }

    override fun build(): Edge {
        val target = resolvedTarget
            ?: error("Edge '$edgeName' has not been finalized — call schema.finalize() first")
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
    fun required(): HasOneBuilder<Target> = apply { checkNotFrozen(); required = true }

    fun comment(text: String): HasOneBuilder<Target> = apply { checkNotFrozen(); comment = text }

    operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): HasOneBuilder<Target> {
        bindDeclaration(property, thisRef)
        return this
    }

    operator fun getValue(thisRef: Any?, property: KProperty<*>): HasOneBuilder<Target> = this

    override fun resolve(registry: Map<KClass<out EntSchema>, EntSchema>, owner: KClass<out EntSchema>) {
        resolvedTarget = registry[targetClass]
            ?: error("Edge '$edgeName': target schema ${targetClass.simpleName} not found in registry")
    }

    override fun build(): Edge {
        val target = resolvedTarget
            ?: error("Edge '$edgeName' has not been finalized — call schema.finalize() first")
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
    private var junctionSourceProp: KProperty1<out EntSchema, *>? = null
    private var junctionTargetProp: KProperty1<out EntSchema, *>? = null
    private var mode: ManyToManyMode? = null
    private var comment: String? = null

    // Resolved during finalize
    private var resolvedTarget: EntSchema? = null
    private var resolvedThrough: ManyToManyThrough? = null

    /**
     * Declare the relationship as a pure link table. The junction
     * schema is relationship storage; direct M2M helpers are eligible
     * for generation when the
     * junction satisfies the helper-eligibility constraints.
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
        checkNotFrozen()
        check(this.mode == null) {
            "manyToMany edge '$diagnosticName' has both throughLink() and throughEntity() — pick one"
        }
        this.junctionClass = junctionClass
        this.junctionSourceProp = sourceEdge
        this.junctionTargetProp = targetEdge
        this.mode = mode
    }

    fun comment(text: String): ManyToManyBuilder<Target> = apply { checkNotFrozen(); comment = text }

    operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): ManyToManyBuilder<Target> {
        bindDeclaration(property, thisRef)
        return this
    }

    operator fun getValue(thisRef: Any?, property: KProperty<*>): ManyToManyBuilder<Target> = this

    override fun resolve(registry: Map<KClass<out EntSchema>, EntSchema>, owner: KClass<out EntSchema>) {
        resolvedTarget = registry[targetClass]
            ?: error("Edge '$edgeName': target schema ${targetClass.simpleName} not found in registry")

        val jc = junctionClass
            ?: error(
                "manyToMany edge '$edgeName' must declare a write model — call either " +
                    "throughLink<Junction>(sourceEdge, targetEdge) (pure relationship storage) or " +
                    "throughEntity<Junction>(sourceEdge, targetEdge) (junction is a domain entity)",
            )
        val junctionInstance = registry[jc]
            ?: error("Edge '$edgeName': junction schema ${jc.simpleName} not found in registry")
        val resolvedMode = mode
            ?: error("manyToMany edge '$edgeName' is missing a write model — internal state error")

        @Suppress("UNCHECKED_CAST")
        val srcProp = junctionSourceProp!! as KProperty1<EntSchema, *>
        @Suppress("UNCHECKED_CAST")
        val tgtProp = junctionTargetProp!! as KProperty1<EntSchema, *>

        if (srcProp == tgtProp) {
            error(
                "manyToMany edge '$edgeName': sourceEdge and targetEdge are the same junction " +
                    "property '${srcProp.name}' on ${jc.simpleName} — pass two distinct belongsTo " +
                    "refs (one pointing at the declaring schema, one at the M2M target).",
            )
        }

        val srcHandle = resolvePropertySafely(srcProp, junctionInstance, edgeName, "sourceEdge")
        val tgtHandle = resolvePropertySafely(tgtProp, junctionInstance, edgeName, "targetEdge")

        val srcBuilder = srcHandle as? BelongsToBuilder<*>
            ?: error("Edge '$edgeName': sourceEdge '${srcProp.name}' does not resolve to a belongsTo edge")
        val tgtBuilder = tgtHandle as? BelongsToBuilder<*>
            ?: error("Edge '$edgeName': targetEdge '${tgtProp.name}' does not resolve to a belongsTo edge")

        val ownerInstance = registry[owner]
            ?: error("Edge '$edgeName': declaring schema ${owner.simpleName} not found in registry")
        val targetInstance = resolvedTarget!!

        // The junction's sourceEdge must point back at the declaring schema, and
        // the targetEdge at the M2M target — otherwise the relationship is
        // miswired and would resolve to FK columns on the wrong side at codegen.
        if (registry[srcBuilder.targetClass] !== ownerInstance) {
            error(
                "manyToMany edge '$edgeName': sourceEdge '${srcBuilder.edgeName}' on " +
                    "${jc.simpleName} targets ${srcBuilder.targetClass.simpleName}, not the declaring " +
                    "schema ${owner.simpleName} — pass the junction belongsTo that points back at the " +
                    "schema declaring this manyToMany.",
            )
        }
        if (registry[tgtBuilder.targetClass] !== targetInstance) {
            error(
                "manyToMany edge '$edgeName': targetEdge '${tgtBuilder.edgeName}' on " +
                    "${jc.simpleName} targets ${tgtBuilder.targetClass.simpleName}, not the M2M target " +
                    "${targetClass.simpleName} — pass the junction belongsTo that points at the " +
                    "manyToMany<Target> type parameter.",
            )
        }

        resolvedThrough = when (resolvedMode) {
            ManyToManyMode.LINK -> ManyToManyThrough.LinkTable(junctionInstance, srcBuilder.edgeName, tgtBuilder.edgeName)
            ManyToManyMode.ENTITY -> ManyToManyThrough.ThroughEntity(junctionInstance, srcBuilder.edgeName, tgtBuilder.edgeName)
        }
    }

    override fun build(): Edge {
        val target = resolvedTarget
            ?: error("Edge '$edgeName' has not been finalized — call schema.finalize() first")
        val t = resolvedThrough
            ?: error(
                "manyToMany edge '$edgeName' must declare a write model — call either " +
                    "throughLink<Junction>(...) or throughEntity<Junction>(...)",
            )
        return Edge(
            name = edgeName,
            target = target,
            kind = EdgeKind.ManyToMany(t),
            comment = comment,
            declarationName = declarationName,
        )
    }
}
