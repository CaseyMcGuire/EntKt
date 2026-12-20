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
import entkt.codegen.columnName
import entkt.codegen.entityName
import entkt.codegen.kotlinpoet.MUST_USE_RETURN_VALUES
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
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
import entkt.schema.Index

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
) {
    /** This node and every node below it, each parent before its children. */
    fun findAllNodes(): List<IndexPrefixNode> {
        val nodes = mutableListOf(this)

        for (child in children) {
            nodes.addAll(child.node.findAllNodes())
        }

        return nodes
    }
}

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
internal fun resolveIndexColumns(schema: EntSchema): Map<String, ResolvedIndexColumn> {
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

    for (fk in computeEdgeFks(schema)) {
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
 * Why [index] generates no equality helpers, or null when it does. [columnNameToColumn] comes
 * from [resolveIndexColumns].
 */
internal fun findIndexHelperIneligibilityReason(
    index: Index,
    columnNameToColumn: Map<String, ResolvedIndexColumn>,
): String? {
    if (index.where != null) {
        return "partial indexes do not support equality helpers"
    }
    if (index.using != null || index.opclasses != null || index.with != null) {
        return "native indexes do not support equality helpers"
    }

    val hasIneligibleColumn = index.fields.any { columnName ->
        !columnNameToColumn.getValue(columnName).equalityEligible
    }
    if (hasIneligibleColumn) {
        return "one or more indexed column types do not support equality helpers"
    }

    return null
}

/**
 * The eligible indexes that generate helpers, in a stable order:
 * explicit non-partial, non-native `index(...)` declarations first, then
 * synthesized single-column unique indexes from unique non-PK columns
 * (mirrors [SchemaInspector] / migration synthesis). An explicit index is
 * dropped whole if any column is not [isEqualityEligible]; duplicate
 * (columns, unique) shapes are de-duplicated.
 */
internal fun eligibleResolvedIndexes(schema: EntSchema): List<ResolvedIndex> {
    val cols = resolveIndexColumns(schema)
    val result = mutableListOf<ResolvedIndex>()
    val seen = mutableSetOf<Pair<List<String>, Boolean>>()

    for (idx in schema.indexes()) {
        if (findIndexHelperIneligibilityReason(idx, cols) != null) {
            continue
        }
        val rc = idx.fields.map { cols.getValue(it) }
        val key = rc.map { it.columnName } to idx.unique
        if (seen.add(key)) result.add(ResolvedIndex(idx.name, rc, idx.unique, idx.declarationName))
    }

    val table = schema.tableName
    for (col in columnMetadataFor(schema)) {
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
 * namespace entirely).
 */
internal fun indexHelperTree(schema: EntSchema): IndexPrefixNode? {
    val indexes = eligibleResolvedIndexes(schema)
    if (indexes.isEmpty()) return null
    return buildIndexNode(emptyList(), indexes)
}

internal fun indexStageSimpleName(prefix: List<ResolvedIndexColumn>): String =
    prefix.joinToString("") { it.propertyName.replaceFirstChar { c -> c.uppercase() } }

internal fun indexRangeStageSimpleName(prefix: List<ResolvedIndexColumn>, col: ResolvedIndexColumn): String =
    indexStageSimpleName(prefix + col) + "Range"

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
internal fun indexHelperPathsByName(schema: EntSchema): Map<String, List<String>> =
    eligibleResolvedIndexes(schema).associate { it.name to helperPathsForIndex(it) }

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
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val PREDICATE = ClassName("entkt.query", "Predicate")
        private val READ_RESULT = ClassName("entkt.runtime.result", "ReadResult")
        private val INDEX_RANGE_BUILDER = ClassName("entkt.query", "IndexRangeBuilder")
        private val LIST = ClassName("kotlin.collections", "List")

        // Index stages carry the read-runtime contract, not the full EntClient —
        // otherwise the validation read repos could not expose `indexes` without
        // smuggling a full client into validator-reachable objects.
        private const val ENT_READ_RUNTIME_NAME = "EntReadRuntime"
    }

    private val viewerContext = viewerContextType(viewer)
    fun generateFileSpec(schema: EntSchema): FileSpec? {
        val entityName = schema.entityName
        val root = indexHelperTree(schema) ?: return null
        val namedIndexes = eligibleResolvedIndexes(schema).filter { it.declarationName != null }

        val entityClass = ClassName(packageName, entityName)
        val queryClass = surface.queryClass(packageName, entityName)
        val indexesClass = surface.indexesClass(packageName, entityName)
        val clientClass = ClassName(packageName, ENT_READ_RUNTIME_NAME)
        val emitter = Emitter(entityClass, queryClass, indexesClass, clientClass)

        val indexesType = classType(indexesClass) {
            addAnnotation(MUST_USE_RETURN_VALUES)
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

            addFunctions(emitter.stageMethods(root))
            for (index in namedIndexes) addFunction(emitter.namedAccessor(index))

            for (child in root.children) addTypes(emitter.buildStageTypes(child.node))
            for (rangeCol in root.rangeColumns) {
                addType(emitter.buildRangeTerminalType(root.prefix, rangeCol))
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

    /** Holds the class names the stage classes share. */
    private inner class Emitter(
        val entityClass: ClassName,
        val queryClass: ClassName,
        val indexesClass: ClassName,
        val clientClass: ClassName,
    ) {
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

        private fun buildSeedStatement(): CodeBlock {
            return codeBlock {
                statement("val q = %T(driver, client).whereAllForInternalUse(predicates)", queryClass)
            }
        }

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
                addCode(buildSeedStatement())
                statement("return q.configure(block)")
            }
        }

        private fun terminal(name: String, returns: TypeName, call: String): FunSpec =
            function(name, returnType = returns) {
                parameter(
                    "viewerContext",
                    viewerContext,
                )
                addCode(buildSeedStatement())
                statement("return q.%L(viewerContext)", call)
            }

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

        private fun stageType(name: String, configure: TypeSpec.Builder.() -> Unit = {}): TypeSpec =
            classType(name) {
                primaryConstructor(stageConstructor())
                addProperties(stageProperties())
                addFunction(queryMethod())
                configure()
            }

        /** The nested stage class for [node] (depth ≥ 1), then those of its children, then its range terminals. */
        fun buildStageTypes(node: IndexPrefixNode): List<TypeSpec> {
            val name = stageName(node.prefix)
            val stage = stageType(name) {
                addFunctions(stageMethods(node))
                if (node.isUniqueTerminal) addFunctions(uniqueTerminals())
            }
            val childStages = node.children.flatMap { child -> buildStageTypes(child.node) }
            val rangeTerminals = node.rangeColumns.map { rangeCol -> buildRangeTerminalType(node.prefix, rangeCol) }

            return listOf(stage) + childStages + rangeTerminals
        }

        /** The nested range-terminal class for a `{ }` block: it only exposes `query()`/`query { }`. */
        fun buildRangeTerminalType(prefix: List<ResolvedIndexColumn>, col: ResolvedIndexColumn): TypeSpec {
            val name = rangeStageName(prefix, col)
            return stageType(name)
        }
    }
}
