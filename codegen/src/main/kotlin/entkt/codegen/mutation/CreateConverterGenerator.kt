package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import entkt.codegen.columnName
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.viewerContextType
import entkt.runtime.driver.IdStrategy
import entkt.schema.Field
import entkt.schema.FieldType

/** Schema-specific conversions only; runtime owns hook folding, lifecycle ordering, and I/O. */
internal class CreateConverterGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
        private val CREATE_MUTATION_CONVERTER =
            ClassName("entkt.runtime.mutation.execution", "CreateMutationConverter")
        private val CREATE_MUTATION_HOOK_STATE_CONVERTER =
            ClassName("entkt.runtime.mutation.execution", "CreateMutationHookStateConverter")
        private val MUTATION_VALIDATION_VIOLATION = ClassName("entkt.runtime.result", "ValidationViolation")
        private val PREPARED_CREATE = ClassName("entkt.runtime.mutation", "PreparedCreate")
        private val UUID_CLASS = ClassName("java.util", "UUID")
        private val PATCH_OR_ELSE = MemberName("entkt.runtime.mutation", "orElse")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)
    private val clientScopeClass = classNames.entClientScope

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val className = classNames.createConverter(entityName).simpleName
        val createDraftClass = classNames.createDraft(entityName)
        val entityClass = classNames.entity(entityName)
        val candidateClass = classNames.writeCandidate(entityName)
        val beforeSaveStateClass = classNames.beforeSaveState(entityName)
        val beforeCreateStateClass = classNames.beforeCreateState(entityName)
        val fields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys
        val mutableFields = fields.filterNot { it.immutable }
        val mutableEdgeForeignKeys = edgeForeignKeys.filterNot { it.immutable }
        val converterType = CREATE_MUTATION_HOOK_STATE_CONVERTER.parameterizedBy(
            viewer,
            createDraftClass,
            entityClass,
            beforeSaveStateClass,
            beforeCreateStateClass,
        )
        val typeSpec = classType(className) {
            addModifiers(KModifier.INTERNAL)
            addAnnotation(ENTKT_INTERNAL)
            addSuperinterface(converterType)
            addSuperinterface(CREATE_MUTATION_CONVERTER.parameterizedBy(
                createDraftClass,
                candidateClass,
                entityClass,
                beforeCreateStateClass,
            ))
            primaryConstructor {
                parameter("driver", DRIVER)
                parameter("client", clientScopeClass)
            }
            property("driver", DRIVER) {
                addModifiers(KModifier.PRIVATE)
                initializer("driver")
            }
            property("client", clientScopeClass) {
                addModifiers(KModifier.PRIVATE)
                initializer("client")
            }
            function("toBeforeSaveState", beforeSaveStateClass) {
                addModifiers(KModifier.OVERRIDE)
                parameter("draft", createDraftClass)
                addCode(codeBlock {
                    add("return %T(\n", beforeSaveStateClass)
                    indent()
                    mutableFields.forEach { field ->
                        add(
                            "%L = if (draft.isSet(%T.%L)) %T.Set(draft.%L) else %T.Unset,\n",
                            field.apiName,
                            entityClass,
                            field.apiName,
                            FIELD_PATCH,
                            field.apiName,
                            FIELD_PATCH,
                        )
                    }
                    mutableEdgeForeignKeys.forEach { foreignKey ->
                        add(
                            "%L = if (draft.isSet(%T.%L)) %T.Set(draft.%L) else %T.Unset,\n",
                            foreignKey.propertyName,
                            entityClass,
                            foreignKey.propertyName,
                            FIELD_PATCH,
                            foreignKey.propertyName,
                            FIELD_PATCH,
                        )
                    }
                    unindent()
                    add(")\n")
                })
            }
            function("toBeforeCreateState", beforeCreateStateClass) {
                addModifiers(KModifier.OVERRIDE)
                parameter("viewerContext", viewerContext)
                parameter("draft", createDraftClass)
                parameter("beforeSaveState", beforeSaveStateClass)
                addCode(codeBlock {
                    add("return %T(\n", beforeCreateStateClass)
                    indent()
                    add("client = client,\n")
                    add("viewerContext = viewerContext,\n")
                    fields.forEach { field ->
                        if (field.immutable) {
                            add(
                                "%L = if (draft.isSet(%T.%L)) %T.Set(draft.%L) else %T.Unset,\n",
                                field.apiName,
                                entityClass,
                                field.apiName,
                                FIELD_PATCH,
                                field.apiName,
                                FIELD_PATCH,
                            )
                        } else {
                            add("%L = beforeSaveState.%L,\n", field.apiName, field.apiName)
                        }
                    }
                    edgeForeignKeys.forEach { foreignKey ->
                        if (foreignKey.immutable) {
                            add(
                                "%L = if (draft.isSet(%T.%L)) %T.Set(draft.%L) else %T.Unset,\n",
                                foreignKey.propertyName,
                                entityClass,
                                foreignKey.propertyName,
                                FIELD_PATCH,
                                foreignKey.propertyName,
                                FIELD_PATCH,
                            )
                        } else {
                            add("%L = beforeSaveState.%L,\n", foreignKey.propertyName, foreignKey.propertyName)
                        }
                    }
                    unindent()
                    add(")\n")
                })
            }
            addFunction(buildRequiredInputViolationsFunction(entitySpec))
            addFunction(buildResolveFunction(entitySpec))
            addFunction(buildCreateFieldViolationsFunction(entitySpec))
        }
        return kotlinFile(packageName, className) {
            addAnnotation(entktInternalFileOptIn())
            addType(typeSpec)
        }
    }

    /** Describe required inputs in the final before-create hook state. */
    fun buildRequiredInputViolationsFunction(entitySpec: EntityGenerationSpec): FunSpec {
        val entityName = entitySpec.entityName
        val stateClass = classNames.beforeCreateState(entityName)
        val allFields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys
        return function(
            "requiredInputViolations",
            returnType = List::class.asClassName().parameterizedBy(MUTATION_VALIDATION_VIOLATION),
        ) {
            addModifiers(KModifier.OVERRIDE)
            parameter("state", stateClass)
            for (field in allFields) {
                if (field.nullable || field.default != null) {
                    continue
                }
                val prop = field.apiName
                val condition = CodeBlock.of("state.%L.%M(null) == null", prop, PATCH_OR_ELSE)
                addStatement(
                    "if (%L) return·listOf(%T(%S, field = %S))",
                    condition,
                    MUTATION_VALIDATION_VIOLATION,
                    "$prop is required",
                    prop,
                )
            }
            for (foreignKey in edgeForeignKeys) {
                if (!foreignKey.required || foreignKey.default != null) {
                    continue
                }
                val prop = foreignKey.propertyName
                val condition = CodeBlock.of("state.%L.%M(null) == null", prop, PATCH_OR_ELSE)
                addStatement(
                    "if (%L) return·listOf(%T(%S, field = %S))",
                    condition,
                    MUTATION_VALIDATION_VIOLATION,
                    "$prop is required",
                    prop,
                )
            }
            addStatement("return emptyList()")
        }
    }

    /** Resolve final hook fields directly; the original draft supplies only an explicit ID. */
    fun buildResolveFunction(entitySpec: EntityGenerationSpec): FunSpec {
        val entityName = entitySpec.entityName
        val draftClass = classNames.createDraft(entityName)
        val stateClass = classNames.beforeCreateState(entityName)
        val candidateClass = classNames.writeCandidate(entityName)
        val allFields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys
        return function(
            "resolve",
            returnType = PREPARED_CREATE.parameterizedBy(candidateClass),
        ) {
            addModifiers(KModifier.OVERRIDE)
            parameter("originalDraft", draftClass)
            parameter("state", stateClass)
            addCode(buildResolvedCreateStatements(entitySpec))
            val candidateArgs = buildCandidateArgs(allFields, edgeForeignKeys)
            addStatement("val candidate = %T(${candidateArgs.joinToString(", ")})", candidateClass)
            addCode(codeBlock {
                add("return %T(\n", PREPARED_CREATE)
                add("  values = values,\n")
                add("  candidate = candidate,\n")
                add(")\n")
            })
        }
    }

    /** Check storage shape on the stable resolved candidate; policy rules own field validation. */
    fun buildCreateFieldViolationsFunction(entitySpec: EntityGenerationSpec): FunSpec {
        val entityName = entitySpec.entityName
        val candidateClass = classNames.writeCandidate(entityName)
        val allFields = entitySpec.nonForeignKeyFields
        return function(
            "fieldViolations",
            returnType = List::class.asClassName().parameterizedBy(MUTATION_VALIDATION_VIOLATION),
        ) {
            addModifiers(KModifier.OVERRIDE)
            parameter("candidate", candidateClass)
            for (field in allFields) {
                if (field.type == FieldType.PGVECTOR) {
                    val dimensions =
                        (field.storage as? entkt.schema.ColumnStorage.Native)?.dimensions
                            ?: error(
                                "pgvector field '${field.apiName}' missing dimensions metadata",
                            )
                    val condition = if (field.nullable) {
                        CodeBlock.of(
                            "candidate.%L != null && candidate.%L.dimensions != %L",
                            field.apiName,
                            field.apiName,
                            dimensions,
                        )
                    } else {
                        CodeBlock.of(
                            "candidate.%L.dimensions != %L",
                            field.apiName,
                            dimensions,
                        )
                    }
                    addStatement(
                        "if (%L) return·listOf(%T(%S, field = %S))",
                        condition,
                        MUTATION_VALIDATION_VIOLATION,
                        "${field.apiName} expects vector($dimensions)",
                        field.apiName,
                    )
                }
            }
            addStatement("return emptyList()")
        }
    }

    /**
     * Build the pure preparation body shared by scalar and batch create:
     * field extraction with defaults, FK resolution, and the driver
     * `values` map. Hooks, validation, entity rules, privacy, and I/O are
     * deliberately absent.
     */
    private fun buildResolvedCreateStatements(entitySpec: EntityGenerationSpec): CodeBlock {
        val builder = CodeBlock.builder()
        val entityName = entitySpec.entityName
        val allFields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys
        val idStrategy = entitySpec.idStrategy
        val preparedValueNames = preparedCreateValueNames(allFields, edgeForeignKeys)

        // ---- Bind each property to a local. ----
        // Required inputs have already passed the executor-owned validation phase.
        // checkNotNull therefore asserts an internal lifecycle invariant rather than
        // reporting user input validation from resolution.
        for (field in allFields) {
            val prop = field.apiName
            val required = !field.nullable && field.default == null
            when {
                required -> builder.addStatement(
                    "val %L = checkNotNull(state.%L.%M(null)) { %S }",
                    preparationLocal(prop),
                    prop,
                    PATCH_OR_ELSE,
                    "$prop missing after required-input validation",
                )
                field.default != null && field.nullable -> builder.addStatement(
                    "val %L = if (state.%L is %T.Set) state.%L.value else %L",
                    preparationLocal(prop),
                    prop,
                    FIELD_PATCH,
                    prop,
                    defaultCodeBlock(field),
                )
                field.default != null -> {
                    builder.addStatement(
                        "val %L = if (state.%L is %T.Set) checkNotNull(state.%L.value) { %S } else %L",
                        preparationLocal(prop),
                        prop,
                        FIELD_PATCH,
                        prop,
                        "$prop missing after required-input validation",
                        defaultCodeBlock(field),
                    )
                }
                else -> builder.addStatement("val %L = state.%L.%M(null)", preparationLocal(prop), prop, PATCH_OR_ELSE)
            }
        }

        for (foreignKey in edgeForeignKeys) {
            when {
                foreignKey.required && foreignKey.default != null -> builder.addStatement(
                    "val %L = if (state.%L is %T.Set) checkNotNull(state.%L.value) { %S } else %L",
                    preparationLocal(foreignKey.propertyName),
                    foreignKey.propertyName,
                    FIELD_PATCH,
                    foreignKey.propertyName,
                    "${foreignKey.propertyName} missing after required-input validation",
                    foreignKeyDefaultCodeBlock(foreignKey),
                )
                !foreignKey.required && foreignKey.default != null -> builder.addStatement(
                    "val %L = if (state.%L is %T.Set) state.%L.value else %L",
                    preparationLocal(foreignKey.propertyName),
                    foreignKey.propertyName,
                    FIELD_PATCH,
                    foreignKey.propertyName,
                    foreignKeyDefaultCodeBlock(foreignKey),
                )
                foreignKey.required -> builder.addStatement(
                    "val %L = checkNotNull(state.%L.%M(null)) { %S }",
                    preparationLocal(foreignKey.propertyName),
                    foreignKey.propertyName,
                    PATCH_OR_ELSE,
                    "${foreignKey.propertyName} missing after required-input validation",
                )
                // Nullable + no default: pass through, may be null.
                else -> builder.addStatement(
                    "val %L = state.%L.%M(null)",
                    preparationLocal(foreignKey.propertyName),
                    foreignKey.propertyName,
                    PATCH_OR_ELSE,
                )
            }
        }

        // Detach mutable caller-owned values once at the preparation boundary.
        // Both the driver row and the WriteCandidate share this prepared value.
        // Privacy and validation rules must treat it as read-only.
        // A callback that retained the caller's original JSON graph
        // therefore cannot change a later rule's input or the pending write.
        val entityClass = classNames.entity(entityName)
        for (field in allFields) {
            if (field.type != FieldType.JSON) {
                continue
            }
            val prepared = preparedValueNames.getValue(field)
            builder.addStatement(
                "val %L = driver.copyJsonValue(%T.TABLE, %S, %L)",
                prepared,
                entityClass,
                field.columnName,
                preparationLocal(field.apiName),
            )
        }

        // ---- Build the row map. ----
        val valuesMap = codeBlock {
            add("val values: Map<String, Any?> = mapOf(\n")

            if (idStrategy == IdStrategy.CLIENT_UUID) {
                add("  %S to %T.randomUUID(),\n", "id", UUID_CLASS)
            } else if (idStrategy == IdStrategy.EXPLICIT) {
                add("  %S to originalDraft.id,\n", "id")
            }

            for (field in allFields) {
                val prop = field.apiName
                val preparedProp = preparedValueNames.getValue(field)
                val col = field.columnName
                if (field.type == FieldType.ENUM) {
                    if (field.nullable) {
                        add("  %S to %L?.name,\n", col, preparationLocal(prop))
                    } else {
                        add("  %S to %L.name,\n", col, preparationLocal(prop))
                    }
                } else if (field.type == FieldType.PGVECTOR) {
                    add("  %S to %L,\n", col, preparationLocal(prop))
                } else {
                    add("  %S to %L,\n", col, preparedProp)
                }
            }
            for (foreignKey in edgeForeignKeys) {
                add("  %S to %L,\n", foreignKey.columnName, preparationLocal(foreignKey.propertyName))
            }
            add(")\n")
        }

        builder.add(valuesMap)

        return builder.build()
    }

    private fun foreignKeyDefaultCodeBlock(foreignKey: EdgeForeignKey): CodeBlock {
        // Field-backed FK defaults come from the backing field's
        // `.default(...)`. Only Int/Long are reachable today (UUID and
        // bytes have no DSL default), and both render via the
        // KotlinPoet primitive literal path.
        return primitiveLiteralCodeBlock(foreignKey.default!!)
    }

    private fun defaultCodeBlock(field: Field): CodeBlock {
        val value = field.default!!
        return when {
            field.type == FieldType.INSTANT && value == "now" ->
                CodeBlock.of("%T.now()", ClassName("java.time", "Instant"))
            field.type == FieldType.DATE -> {
                val date = value as java.time.LocalDate
                CodeBlock.of(
                    "%T.of(%L, %L, %L)", ClassName("java.time", "LocalDate"),
                    date.year, date.monthValue, date.dayOfMonth,
                )
            }
            field.type == FieldType.ENUM -> {
                val enumConstant = value as Enum<*>
                val enumType = field.resolvedTypeName()
                CodeBlock.of("%T.%L", enumType, enumConstant.name)
            }
            else -> primitiveLiteralCodeBlock(value)
        }
    }

    /**
     * Render a primitive default value as a Kotlin source literal.
     * Strings go through KotlinPoet's `%S` format, which handles
     * everything the prior hand-rolled escaper missed — `$` (string
     * template interpolation), `\n` / `\r` / `\t` (literal control
     * chars in the source string), unicode escapes — by emitting a
     * properly-quoted Kotlin literal. Numbers and booleans render
     * via `%L` since they have no escape concerns.
     */
    private fun primitiveLiteralCodeBlock(value: Any): CodeBlock = when (value) {
        is String -> CodeBlock.of("%S", value)
        is Boolean -> CodeBlock.of("%L", value)
        is Number -> CodeBlock.of("%L", value)
        else -> CodeBlock.of("%L", value)
    }

    private fun buildCandidateArgs(allFields: List<Field>, edgeForeignKeys: List<EdgeForeignKey>): List<String> {
        val args = mutableListOf<String>()
        val preparedValueNames = preparedCreateValueNames(allFields, edgeForeignKeys)
        for (field in allFields) {
            args.add("${field.apiName} = ${preparedValueNames.getValue(field)}")
        }
        for (foreignKey in edgeForeignKeys) {
            args.add("${foreignKey.propertyName} = ${preparationLocal(foreignKey.propertyName)}")
        }
        return args
    }

    /**
     * Name for a local bound in the create-preparation body.
     *
     * Preparation locals must not be named after the field's API name:
     * the same function also binds fixed locals (`candidate`, `values`,
     * `entity`, `row`, …), so a schema declaring `val values by
     * string("values_col")` would emit two `val values` declarations and
     * generate uncompilable source.
     *
     * The framework's `_` prefix is reserved — declaration names must be
     * lower-camel identifiers — so a prefixed local can never collide
     * with a field, an FK, or a future fixed local that follows the same
     * convention.
     */
    private fun preparationLocal(apiName: String): String =
        "_entktValue${apiName.replaceFirstChar { it.uppercaseChar() }}"

    private fun preparedCreateValueNames(
        allFields: List<Field>,
        edgeForeignKeys: List<EdgeForeignKey>,
    ): Map<Field, String> {
        val usedNames = buildSet {
            allFields.forEach { add(it.apiName) }
            edgeForeignKeys.forEach { add(it.propertyName) }
        }
            .toMutableSet()

        return allFields.associateWith { field ->
            val property = field.apiName
            if (field.type != FieldType.JSON) {
                preparationLocal(property)
            } else {
                var generated = "_entktPrepared${property.replaceFirstChar { it.uppercaseChar() }}"
                while (!usedNames.add(generated)) generated += "_"
                generated
            }
        }
    }
}
