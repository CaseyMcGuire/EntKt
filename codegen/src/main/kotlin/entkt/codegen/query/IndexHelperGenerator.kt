package entkt.codegen.query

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
import entkt.codegen.GeneratedClassNames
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
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.IndexChild
import entkt.codegen.metadata.IndexColumnGenerationSpec
import entkt.codegen.metadata.IndexGenerationSpec
import entkt.codegen.metadata.IndexPrefixNode
import entkt.codegen.metadata.indexHelperValueParamName
import entkt.codegen.metadata.indexRangeStageSimpleName
import entkt.codegen.metadata.indexStageSimpleName
import entkt.codegen.metadata.viewerContextType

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
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec? {
        val entityName = entitySpec.entityName
        val root = entitySpec.indexHelperTree ?: return null
        val namedIndexes = entitySpec.indexesWithHelpers.filter { it.declarationName != null }

        val entityClass = classNames.entity(entityName)
        val queryClass = classNames.query(entityName, surface)
        val indexesClass = classNames.indexes(entityName, surface)
        // Index stages carry the read-runtime contract, not the full EntClient —
        // otherwise the validation read repos could not expose `indexes` without
        // smuggling a full client into validator-reachable objects.
        val clientClass = classNames.entReadRuntime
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

        private fun stageName(prefix: List<IndexColumnGenerationSpec>): String =
            indexStageSimpleName(prefix)

        private fun rangeStageName(prefix: List<IndexColumnGenerationSpec>, col: IndexColumnGenerationSpec): String =
            indexRangeStageSimpleName(prefix, col)

        private fun stageClass(prefix: List<IndexColumnGenerationSpec>): ClassName =
            indexesClass.nestedClass(stageName(prefix))

        private fun rangeStageClass(
            prefix: List<IndexColumnGenerationSpec>,
            col: IndexColumnGenerationSpec,
        ): ClassName =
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
        fun namedAccessor(index: IndexGenerationSpec): FunSpec =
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

        private fun rangeMethod(node: IndexPrefixNode, col: IndexColumnGenerationSpec): FunSpec {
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
            val scopeClass = classNames.queryScope(entityClass.simpleName)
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
        fun buildRangeTerminalType(prefix: List<IndexColumnGenerationSpec>, col: IndexColumnGenerationSpec): TypeSpec {
            val name = rangeStageName(prefix, col)
            return stageType(name)
        }
    }
}
