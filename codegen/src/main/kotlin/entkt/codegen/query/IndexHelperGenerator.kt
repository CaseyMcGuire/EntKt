package entkt.codegen.query

import entkt.codegen.apiName
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.UNIT
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.columnName
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.constructor
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.columnMetadataFor
import entkt.codegen.metadata.computeEdgeFks
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.scalarFields
import entkt.codegen.metadata.toTypeName
import entkt.codegen.metadata.viewerContextType
import entkt.schema.ColumnStorage
import entkt.schema.EntSchema
import entkt.schema.FieldType

private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
private val PREDICATE = ClassName("entkt.query", "Predicate")
private val READ_RESULT = ClassName("entkt.runtime.result", "ReadResult")
private val INDEX_RANGE_BUILDER = ClassName("entkt.query", "IndexRangeBuilder")
private val LIST = ClassName("kotlin.collections", "List")

// Index stages carry the read-runtime contract, not the full EntClient —
// otherwise the validation read repos could not expose `indexes` without
// smuggling a full client into validator-reachable objects.
private const val ENT_READ_RUNTIME_NAME = "EntReadRuntime"

/**
 * Property names that, if used verbatim as the equality value parameter,
 * would shadow a stage member or force a backtick-escaped soft keyword.
 * Such columns get a `${propertyName}Value` parameter instead.
 */
private val RESERVED_PARAM_NAMES = setOf("driver", "client", "predicates", "value")

/**
 * The non-null value-parameter name for an equality helper. Echoes the
 * column-ref property name (matching the RFC's `authorId(authorId)` shape)
 * unless that would shadow a stage member or be a soft keyword, in which
 * case it is suffixed. Shared by the generator and the schema-printer path
 * rendering so they never diverge.
 */
internal fun indexHelperValueParamName(col: ResolvedIndexColumn): String =
    if (col.propertyName in RESERVED_PARAM_NAMES) "${col.propertyName}Value" else col.propertyName

/**
 * One indexed column resolved to everything index-helper codegen needs:
 * its physical [columnName], the generated column-ref [propertyName]
 * (which is also the helper method name), the non-null parameter
 * [paramType], whether it admits range blocks ([ordered]), whether it
 * is generally helper-eligible ([equalityEligible]), and [nullable] (used
 * to gate unique terminals).
 *
 * Names mirror the entity companion column refs exactly: `id` → `id`,
 * scalar fields → `field.apiName`, FK columns →
 * `EdgeFk.propertyName` (implicit `${camel(edge)}Id`, field-backed = the
 * captured declaration name). See [resolveIndexColumns].
 */
internal data class ResolvedIndexColumn(
    val columnName: String,
    val propertyName: String,
    val paramType: TypeName,
    val ordered: Boolean,
    val equalityEligible: Boolean,
    val nullable: Boolean,
)

/** An index resolved to its eligible columns (declared order) plus its unique flag. */
internal data class ResolvedIndex(
    val name: String,
    val columns: List<ResolvedIndexColumn>,
    val unique: Boolean,
    val declarationName: String? = null,
)

/**
 * A node in the left-prefix tree of eligible indexes. The root carries an
 * empty [prefix] (the `indexes` namespace itself); every other node is a
 * bound equality prefix reached by chaining stage methods.
 *
 * - [children]: the next equality columns valid after this prefix.
 * - [rangeColumns]: the next ordered columns that also get a `{ }`
 *   range overload (a range overload terminates the chain).
 * - [isUniqueTerminal]: true when this prefix exactly equals the full
 *   column list of an eligible unique index whose columns are all
 *   non-nullable — only then is the canonical `find()` terminal
 *   exposed.
 */
internal class IndexPrefixNode(
    val prefix: List<ResolvedIndexColumn>,
    val children: List<IndexChild>,
    val rangeColumns: List<ResolvedIndexColumn>,
    val isUniqueTerminal: Boolean,
)

internal class IndexChild(val column: ResolvedIndexColumn, val node: IndexPrefixNode)

/** A column type is range-eligible when it maps to an ordered query column (gt/gte/lt/lte). */
private fun isOrdered(type: FieldType): Boolean = when (type) {
    FieldType.STRING,
    FieldType.INT, FieldType.LONG, FieldType.FLOAT, FieldType.DOUBLE,
    FieldType.INSTANT, FieldType.DATE, FieldType.UUID -> true
    else -> false
}

/**
 * A column is equality-helper eligible unless it is a btree-incompatible
 * type. Mirrors the RFC's exclusion list: typed JSON, pgvector, BYTES,
 * and any column with native `ColumnStorage.Native`.
 */
private fun isEqualityEligible(type: FieldType, storage: ColumnStorage?): Boolean {
    if (storage is ColumnStorage.Native) return false
    return when (type) {
        FieldType.JSON, FieldType.PGVECTOR, FieldType.BYTES -> false
        else -> true
    }
}

/**
 * Resolve every indexable column on [schema] to a [ResolvedIndexColumn],
 * keyed by physical column name. Built from `id` + [scalarFields] +
 * [computeEdgeFks] so the keys and generated property names line up 1:1
 * with the entity companion column refs (and so field-backed FK columns
 * use their declaration name, never the column).
 */
internal fun resolveIndexColumns(
    schema: EntSchema,
    schemaToEntityName: Map<EntSchema, String>,
): Map<String, ResolvedIndexColumn> {
    val map = LinkedHashMap<String, ResolvedIndexColumn>()

    val idType = schema.id.type
    map["id"] = ResolvedIndexColumn(
        columnName = "id",
        propertyName = "id",
        paramType = idType.toTypeName(),
        ordered = isOrdered(idType),
        equalityEligible = isEqualityEligible(idType, null),
        nullable = false,
    )

    for (field in scalarFields(schema)) {
        map[field.columnName] = ResolvedIndexColumn(
            columnName = field.columnName,
            propertyName = field.apiName,
            paramType = field.resolvedTypeName(),
            ordered = isOrdered(field.type),
            equalityEligible = isEqualityEligible(field.type, field.storage),
            nullable = field.nullable,
        )
    }

    for (fk in computeEdgeFks(schema, schemaToEntityName)) {
        map[fk.columnName] = ResolvedIndexColumn(
            columnName = fk.columnName,
            propertyName = fk.propertyName,
            paramType = fk.idType.toTypeName(),
            ordered = isOrdered(fk.idType),
            equalityEligible = isEqualityEligible(fk.idType, null),
            nullable = !fk.required,
        )
    }

    return map
}

/**
 * The eligible indexes that generate helpers, in a stable order:
 * explicit non-partial, non-native `index(...)` declarations first, then
 * synthesized single-column unique indexes from unique non-PK columns
 * (mirrors [SchemaInspector] / migration synthesis). An explicit index is
 * dropped whole if any column is not [isEqualityEligible]; duplicate
 * (columns, unique) shapes are de-duplicated.
 */
internal fun eligibleResolvedIndexes(
    schema: EntSchema,
    schemaToEntityName: Map<EntSchema, String>,
): List<ResolvedIndex> {
    val cols = resolveIndexColumns(schema, schemaToEntityName)
    val result = mutableListOf<ResolvedIndex>()
    val seen = mutableSetOf<Pair<List<String>, Boolean>>()

    for (idx in schema.indexes()) {
        val resolved = idx.fields.map { cols[it] }
        val ineligibleReason = when {
            idx.where != null -> "partial indexes do not support equality helpers"
            idx.using != null || idx.opclasses != null || idx.with != null ->
                "native indexes do not support equality helpers"
            resolved.any { it == null } -> "one or more indexed columns could not be resolved"
            resolved.any { it?.equalityEligible == false } ->
                "one or more indexed column types do not support equality helpers"
            else -> null
        }
        if (ineligibleReason != null) {
            check(idx.declarationName == null) {
                "Index '${idx.name}' declared as '${idx.declarationName}' cannot generate a named accessor: " +
                    "$ineligibleReason. Use `=` instead of `by` to declare the storage index without a named accessor."
            }
            continue
        }
        val rc = resolved.filterNotNull()
        val key = rc.map { it.columnName } to idx.unique
        if (seen.add(key)) result.add(ResolvedIndex(idx.name, rc, idx.unique, idx.declarationName))
    }

    val table = schema.tableName
    for (col in columnMetadataFor(schema, schemaToEntityName)) {
        if (!col.unique || col.primaryKey) continue
        val rc = cols[col.name] ?: continue
        if (!rc.equalityEligible) continue
        val key = listOf(rc.columnName) to true
        if (seen.add(key)) {
            result.add(ResolvedIndex("idx_${table}_${col.name}_unique", listOf(rc), true))
        }
    }

    return result
}

/**
 * Build the merged left-prefix tree of eligible indexes for [schema], or
 * `null` when no helpers are eligible (so callers can omit the `indexes`
 * namespace entirely). Throws a clear error when two distinct indexed
 * columns would resolve to the same generated helper name at the same
 * stage.
 */
internal fun indexHelperTree(
    schema: EntSchema,
    schemaToEntityName: Map<EntSchema, String>,
): IndexPrefixNode? {
    val indexes = eligibleResolvedIndexes(schema, schemaToEntityName)
    if (indexes.isEmpty()) return null
    val root = buildIndexNode(emptyList(), indexes)
    checkStageNameCollisions(root)
    checkNamedAccessorCollisions(root, indexes)
    return root
}

private fun checkNamedAccessorCollisions(root: IndexPrefixNode, indexes: List<ResolvedIndex>) {
    val names = mutableMapOf<String, String>()
    for (name in listOf("driver", "client", "equals", "hashCode", "toString", "getClass", "wait", "notify", "notifyAll")) {
        names[name] = "existing member '$name'"
    }
    for (child in root.children) {
        names[child.column.propertyName] = "column helper '${child.column.propertyName}'"
    }
    for (index in indexes) {
        val name = index.declarationName ?: continue
        val previous = names.put(name, "index '${index.name}'")
        check(previous == null) {
            "Named index accessor '$name' for index '${index.name}' collides with $previous in the indexes namespace. " +
                "Rename the index declaration."
        }
        check(index.columns.map { it.propertyName }.distinct().size == index.columns.size) {
            "Named index accessor '$name' for index '${index.name}' would have duplicate parameters. " +
                "A named accessor requires distinct indexed columns."
        }
    }
}

/** `PascalCase` join of a prefix's property names, e.g. [authorId, createdAt] → "AuthorIdCreatedAt". */
internal fun indexStageSimpleName(prefix: List<ResolvedIndexColumn>): String =
    prefix.joinToString("") { it.propertyName.replaceFirstChar { c -> c.uppercase() } }

/** The nested class name of a range-block terminal, e.g. [authorId] + createdAt → "AuthorIdCreatedAtRange". */
internal fun indexRangeStageSimpleName(prefix: List<ResolvedIndexColumn>, col: ResolvedIndexColumn): String =
    indexStageSimpleName(prefix + col) + "Range"

/**
 * Fail fast when two distinct index stages (equality stages and/or
 * range-block terminals) resolve to the same generated nested-class name.
 *
 * Stage names are a separator-less PascalCase join of property names, so
 * distinct prefixes can collide — e.g. `(a_b, c)` and `(a, b_c)` both
 * yield `ABC`, and an equality stage for a column whose name ends in
 * `range` can collide with a range-block terminal. Left unchecked, the
 * emitter would silently bind both chains to whichever class is emitted
 * first, producing a wrong helper surface. The RFC requires a clear error
 * instead.
 */
private fun checkStageNameCollisions(root: IndexPrefixNode) {
    val seen = HashMap<String, String>()
    fun register(name: String, source: String) {
        val prev = seen.put(name, source)
        if (prev != null && prev != source) {
            error(
                "Index helper stage class name collision: '$name' is generated by both " +
                    "$prev and $source. These distinct index stages produce the same staged " +
                    "builder class name. Rename one of the indexed columns (or its generated " +
                    "column-ref property) so the stage names differ.",
            )
        }
    }
    fun visit(node: IndexPrefixNode) {
        if (node.prefix.isNotEmpty()) {
            register(
                indexStageSimpleName(node.prefix),
                "equality prefix [${node.prefix.joinToString(", ") { it.propertyName }}]",
            )
        }
        for (col in node.rangeColumns) {
            register(
                indexRangeStageSimpleName(node.prefix, col),
                "range block on '${col.propertyName}' after [${node.prefix.joinToString(", ") { it.propertyName }}]",
            )
        }
        for (child in node.children) visit(child.node)
    }
    visit(root)
}

private fun buildIndexNode(
    prefix: List<ResolvedIndexColumn>,
    indexes: List<ResolvedIndex>,
): IndexPrefixNode {
    val depth = prefix.size

    // Unique terminal: a unique index whose full column list is exactly
    // this prefix, with no nullable column in it.
    val isUnique = prefix.isNotEmpty() &&
        prefix.all { !it.nullable } &&
        indexes.any { it.unique && it.columns.size == depth }

    // Group the next valid column (at this depth) across every index that
    // shares this prefix.
    val nextOrder = LinkedHashMap<String, ResolvedIndexColumn>()
    val nextIndexes = LinkedHashMap<String, MutableList<ResolvedIndex>>()
    for (idx in indexes) {
        if (idx.columns.size <= depth) continue
        val col = idx.columns[depth]
        nextOrder[col.columnName] = col
        nextIndexes.getOrPut(col.columnName) { mutableListOf() }.add(idx)
    }

    // Two distinct columns must not collapse to the same helper method
    // name at one stage (ambiguous generated surface).
    for ((prop, group) in nextOrder.values.groupBy { it.propertyName }) {
        val distinct = group.map { it.columnName }.distinct()
        if (distinct.size > 1) {
            error(
                "Index helper name collision on '$prop': indexed columns $distinct would " +
                    "both generate the same stage method at the same index prefix. Rename one " +
                    "of the columns or its generated column-ref property.",
            )
        }
    }

    // An ordered column named `query` on a non-root stage would generate a
    // range-block overload `query(block: IndexRangeBuilder<…>.() -> Unit)` that
    // is an ambiguous single-lambda signature against the stage's own
    // `query(block: …QueryScope.() -> Unit = {})` entrypoint — `stage.query { }`
    // would not resolve. Fail with a clear error instead of emitting it.
    if (prefix.isNotEmpty()) {
        val queryClash = nextOrder.values.firstOrNull { it.ordered && it.propertyName == "query" }
        if (queryClash != null) {
            error(
                "Index helper for ordered column 'query' after prefix " +
                    "[${prefix.joinToString(", ") { it.propertyName }}] collides with the generated " +
                    "`query { ... }` builder entrypoint: its range-block overload is an ambiguous " +
                    "single-lambda signature. Rename the indexed column or its generated column-ref property.",
            )
        }
    }

    val children = nextOrder.map { (colName, col) ->
        IndexChild(col, buildIndexNode(prefix + col, nextIndexes.getValue(colName)))
    }
    val rangeColumns = nextOrder.values.filter { it.ordered }.toList()

    return IndexPrefixNode(prefix, children, rangeColumns, isUnique)
}

/**
 * The chained helper paths a single eligible index generates, one per
 * left prefix, used by the schema printer. Example for
 * `(author_id, created_at)`:
 *
 * ```text
 * indexes.authorId(authorId).query()
 * indexes.authorId(authorId).createdAt(createdAt).query()
 * ```
 */
private fun helperPathsForIndex(index: ResolvedIndex): List<String> = buildList {
    for (k in 1..index.columns.size) {
        val chain = index.columns.take(k)
            .joinToString(".") { "${it.propertyName}(${indexHelperValueParamName(it)})" }
        add("indexes.$chain.query()")
    }
    if (index.declarationName != null) {
        val args = index.columns.joinToString(", ") { "${it.propertyName} = ${it.propertyName}" }
        add("indexes.${index.declarationName}($args).query()")
    }
}

/**
 * Index name → generated helper paths for every eligible index on
 * [schema]. Consumed by [SchemaInspector] so the explain/printer output
 * can advertise the generated access paths.
 */
internal fun indexHelperPathsByName(
    schema: EntSchema,
    schemaToEntityName: Map<EntSchema, String>,
): Map<String, List<String>> =
    eligibleResolvedIndexes(schema, schemaToEntityName).associate { it.name to helperPathsForIndex(it) }

/**
 * Emits the full or read-only indexes namespace: the staged, left-prefix
 * index-helper builder reached via `client.<repo>.indexes`.
 *
 * The root class is the empty-prefix node and exposes one method per
 * valid first indexed column. Every deeper stage and every range-block
 * terminal is a class nested inside `${entityName}Indexes` (so two
 * entities can't collide on a stage symbol in the flat generated
 * package — the same nesting precedent as the link-table edge mutators).
 *
 * Every stage delegates to its corresponding generated query family: it seeds
 * the bound prefix predicates with `where(...)` before the caller's own
 * `query { }` block (or before a `first*` terminal), so LOAD privacy,
 * eager-load privacy, and read interceptors all run exactly as they do
 * for a hand-written query.
 *
 * Returns `null` when the schema has no eligible index helpers.
 */
internal class IndexHelperGenerator(
    private val packageName: String,
    viewer: ClassName,
    private val surface: QuerySurface = QuerySurface.Full,
) {
    private val viewerContext = viewerContextType(viewer)
    fun generate(
        entityName: String,
        schema: EntSchema,
        schemaToEntityName: Map<EntSchema, String> = emptyMap(),
    ): FileSpec? {
        val root = indexHelperTree(schema, schemaToEntityName) ?: return null
        val namedIndexes = eligibleResolvedIndexes(schema, schemaToEntityName).filter { it.declarationName != null }

        val entityClass = ClassName(packageName, entityName)
        val queryClass = surface.queryClass(packageName, entityName)
        val indexesClass = surface.indexesClass(packageName, entityName)
        val clientClass = ClassName(packageName, ENT_READ_RUNTIME_NAME)
        val emitter = Emitter(entityClass, queryClass, indexesClass, clientClass)

        val indexesType = classType(indexesClass) {
            primaryConstructor {
                addModifiers(KModifier.INTERNAL)
                parameter("driver", DRIVER)
                parameter("client", clientClass.copy(nullable = true))
            }
            property("driver", DRIVER) {
                addModifiers(KModifier.PRIVATE)
                initializer("driver")
            }
            property("client", clientClass.copy(nullable = true)) {
                addModifiers(KModifier.PRIVATE)
                initializer("client")
            }

            // Root (empty-prefix) first-stage methods live directly on the
            // namespace class; the root has no query()/terminals.
            addFunctions(emitter.stageMethods(root))
            for (index in namedIndexes) addFunction(emitter.namedAccessor(index))

            // Every deeper stage class + range terminal is nested flat under
            // the namespace class.
            for (child in root.children) emitter.emitStageClass(child.node, this)
            for (rangeCol in root.rangeColumns) {
                emitter.emitRangeTerminal(root.prefix, rangeCol, this)
            }
        }

        // The stage constructors reference the `@EntktInternal`-guarded
        // EntReadRuntime; the file-level OptIn consumes the requirement at
        // the declaration sites (query files already carry the same header
        // for their own marked-type usages).
        return kotlinFile(packageName, indexesClass.simpleName) {
            addAnnotation(
                annotation(ClassName("kotlin", "OptIn")) {
                    useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                    addMember("%T::class", ClassName("entkt.query", "EntktInternal"))
                },
            )
            addType(indexesType)
        }
    }

    /**
     * Holds the shared class names and the set of already-emitted nested
     * type names (a cheap guard against two distinct prefixes producing
     * the same PascalCase stage name).
     */
    private inner class Emitter(
        val entityClass: ClassName,
        val queryClass: ClassName,
        val indexesClass: ClassName,
        val clientClass: ClassName,
    ) {
        private val emittedNames = mutableSetOf<String>()
        private val predicatesType = LIST.parameterizedBy(PREDICATE.parameterizedBy(entityClass))
        private val nullableEntity = entityClass.copy(nullable = true)

        private fun stageName(prefix: List<ResolvedIndexColumn>): String =
            indexStageSimpleName(prefix)

        private fun rangeStageName(prefix: List<ResolvedIndexColumn>, col: ResolvedIndexColumn): String =
            indexRangeStageSimpleName(prefix, col)

        private fun stageClass(prefix: List<ResolvedIndexColumn>): ClassName =
            indexesClass.nestedClass(stageName(prefix))

        private fun rangeStageClass(prefix: List<ResolvedIndexColumn>, col: ResolvedIndexColumn): ClassName =
            indexesClass.nestedClass(rangeStageName(prefix, col))

        /**
         * Statements that build `q`, a fresh query seeded with the bound
         * prefix predicates through the runtime's immutable-query helper.
         */
        private fun seedStatements(builder: FunSpec.Builder) {
            builder.addStatement("val q = %T(driver, client).whereAllForInternalUse(predicates)", queryClass)
        }

        /** The equality + range stage methods for [node] (used on the root class and on every stage class). */
        fun stageMethods(node: IndexPrefixNode): List<FunSpec> {
            val funs = mutableListOf<FunSpec>()
            for (child in node.children) {
                funs.add(equalityMethod(node, child))
            }
            for (rangeCol in node.rangeColumns) {
                funs.add(rangeMethod(node, rangeCol))
            }
            return funs
        }

        /** Full-key shortcuts reuse the existing equality chain and its terminal surface. */
        fun namedAccessor(index: ResolvedIndex): FunSpec =
            function(requireNotNull(index.declarationName), returnType = stageClass(index.columns)) {
                val chain = CodeBlock.builder().add("this")
                for (col in index.columns) {
                    // The qualified receiver avoids shadowing, so parameter names can match
                    // the entity properties verbatim even for names like `driver` or `value`.
                    parameter(col.propertyName, col.paramType)
                    chain.add(".%N(%N)", col.propertyName, col.propertyName)
                }
                statement("return %L", chain.build())
            }

        private fun equalityMethod(node: IndexPrefixNode, child: IndexChild): FunSpec {
            val col = child.column
            val paramName = indexHelperValueParamName(col)
            val newPred = CodeBlock.of("%T.%N.eq(%N)", entityClass, col.propertyName, paramName)
            val listExpr =
                if (node.prefix.isEmpty()) CodeBlock.of("listOf(%L)", newPred)
                else CodeBlock.of("predicates + %L", newPred)
            val target = stageClass(child.node.prefix)
            return function(col.propertyName, returnType = target) {
                parameter(paramName, col.paramType)
                statement("return %T(driver, client, %L)", target, listExpr)
            }
        }

        private fun rangeMethod(node: IndexPrefixNode, col: ResolvedIndexColumn): FunSpec {
            val rangeBuilderType = INDEX_RANGE_BUILDER.parameterizedBy(entityClass, col.paramType)
            val blockLambda = LambdaTypeName.get(receiver = rangeBuilderType, returnType = UNIT)
            val target = rangeStageClass(node.prefix, col)
            val listExpr =
                if (node.prefix.isEmpty()) CodeBlock.of("range")
                else CodeBlock.of("predicates + range")
            return function(col.propertyName, returnType = target) {
                parameter("block", blockLambda)
                statement(
                    "val range = %T(%T.%N).apply(block).build()",
                    INDEX_RANGE_BUILDER,
                    entityClass,
                    col.propertyName,
                )
                statement("return %T(driver, client, %L)", target, listExpr)
            }
        }

        private fun queryMethod(): FunSpec {
            val scopeClass = ClassName(packageName, "${entityClass.simpleName}QueryScope")
            val queryLambda = LambdaTypeName.get(receiver = scopeClass, returnType = UNIT)
            return function("query", returnType = queryClass) {
                parameter("block", queryLambda) { defaultValue("{}") }
                seedStatements(this)
                statement("return q.configure(block)")
            }
        }

        private fun terminal(name: String, returns: TypeName, call: String): FunSpec =
            function(name, returnType = returns) {
                parameter(
                    "viewerContext",
                    viewerContext,
                )
                seedStatements(this)
                statement("return q.%L(viewerContext)", call)
            }

        // The completed unique-index helper exposes one canonical
        // terminal: `find(): ReadResult<Entity?>` delegating to the
        // canonical firstOrNull(). Nullable-throwing/visible/error
        // handling are result projections (getOrThrow, visibleOrNull),
        // not additional database terminals; `query()` remains for
        // further composition.
        private fun uniqueTerminals(): List<FunSpec> = listOf(
            terminal("find", READ_RESULT.parameterizedBy(nullableEntity), "firstOrNull"),
        )

        private fun stageConstructor(): FunSpec =
            constructor {
                addModifiers(KModifier.INTERNAL)
                parameter("driver", DRIVER)
                parameter("client", clientClass.copy(nullable = true))
                parameter("predicates", predicatesType)
            }

        private fun stageProperties(): List<PropertySpec> = listOf(
            property("driver", DRIVER) {
                addModifiers(KModifier.PRIVATE)
                initializer("driver")
            },
            property("client", clientClass.copy(nullable = true)) {
                addModifiers(KModifier.PRIVATE)
                initializer("client")
            },
            property("predicates", predicatesType) {
                addModifiers(KModifier.PRIVATE)
                initializer("predicates")
            },
        )

        /** Build the state and query entry shared by equality and range stages. */
        private fun stageType(name: String, configure: TypeSpec.Builder.() -> Unit = {}): TypeSpec =
            classType(name) {
                primaryConstructor(stageConstructor())
                addProperties(stageProperties())
                addFunction(queryMethod())
                configure()
            }

        /** Emit the nested stage class for [node] (depth ≥ 1), then recurse into its children + range terminals. */
        fun emitStageClass(node: IndexPrefixNode, container: TypeSpec.Builder) {
            val name = stageName(node.prefix)
            // checkStageNameCollisions ran in indexHelperTree, so a duplicate
            // here is an internal invariant break, not a user-facing collision.
            check(emittedNames.add(name)) { "internal: duplicate index stage class '$name'" }
            val stage = stageType(name) {
                addFunctions(stageMethods(node))
                if (node.isUniqueTerminal) addFunctions(uniqueTerminals())
            }
            container.addType(stage)
            for (child in node.children) emitStageClass(child.node, container)
            for (rangeCol in node.rangeColumns) emitRangeTerminal(node.prefix, rangeCol, container)
        }

        /** Emit the nested range-terminal class for a `{ }` block: it only exposes `query()`/`query { }`. */
        fun emitRangeTerminal(
            prefix: List<ResolvedIndexColumn>,
            col: ResolvedIndexColumn,
            container: TypeSpec.Builder,
        ) {
            val name = rangeStageName(prefix, col)
            check(emittedNames.add(name)) { "internal: duplicate index range stage class '$name'" }
            container.addType(stageType(name))
        }
    }
}
