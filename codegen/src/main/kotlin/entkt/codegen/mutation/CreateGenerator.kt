package entkt.codegen.mutation

import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.BOOLEAN
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.columnName
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.getter
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.setter
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.toTypeName
import entkt.codegen.stagingFieldName
import entkt.runtime.driver.IdStrategy
import entkt.schema.Field
import entkt.schema.FieldType

internal val MUTATION_VALIDATION_VIOLATION = ClassName("entkt.runtime.result", "ValidationViolation")
internal val ENTKT_INTERNAL = ClassName("entkt.query", "EntktInternal")
internal val PREPARED_CREATE = ClassName("entkt.runtime.mutation", "PreparedCreate")

/** Generated code calls opt-in runtime APIs from the application's module. */
internal fun entktInternalFileOptIn(): AnnotationSpec =
    annotation(ClassName("kotlin", "OptIn")) {
        useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
        addMember("%T::class", ENTKT_INTERNAL)
    }

/**
 * Generates `${Entity}CreateDraft`, the receiver of a `create { }` block: a settable property for
 * each field and foreign key, with a record of which ones were assigned.
 *
 * Also builds the three functions that [CreateConverterGenerator] adds to `${Entity}CreateConverter`:
 * `requiredInputViolations`, `resolve` and `fieldViolations`.
 */
internal class CreateGenerator(
    private val packageName: String,
) {
    companion object {
        private val ENTKT_DSL = ClassName("entkt.schema", "EntktDsl")
        private val UUID_CLASS = ClassName("java.util", "UUID")
        private val CREATE_MUTATION_DRAFT =
            ClassName("entkt.runtime.mutation", "CreateMutationDraft")
        private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
        private val PATCH_OR_ELSE = MemberName("entkt.runtime.mutation", "orElse")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val className = classNames.createDraft(entityName).simpleName
        // Backing FK columns are emitted via `edgeForeignKeys` so their generated
        // API name and assignment token come from the relationship. Don't
        // double-emit them as scalar fields.
        val allFields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys

        val entityClass = classNames.entity(entityName)
        val idStrategy = entitySpec.idStrategy
        val idType = entitySpec.schema.id.type.toTypeName()

        val assignedFieldsType = ClassName("entkt.runtime.mutation", "AssignedFields")
        val typeSpec = classType(className) {
            addAnnotation(annotation(ENTKT_DSL))
            addSuperinterface(CREATE_MUTATION_DRAFT.parameterizedBy(entityClass))
            primaryConstructor {
                addAnnotation(ENTKT_INTERNAL)
                if (idStrategy == IdStrategy.EXPLICIT) parameter("id", idType)
            }
            property("assignedFields", assignedFieldsType.parameterizedBy(entityClass)) {
                addModifiers(KModifier.PRIVATE)
                initializer("%T()", assignedFieldsType)
            }
            if (idStrategy == IdStrategy.EXPLICIT) {
                property("id", idType) {
                    addAnnotation(annotation(ENTKT_INTERNAL) {
                        useSiteTarget(AnnotationSpec.UseSiteTarget.PROPERTY)
                    })
                    addModifiers(KModifier.INTERNAL)
                    initializer("id")
                }
            }
            allFields.filterNot { it.nullable }.forEach { field ->
                property(field.apiName.stagingFieldName(), field.resolvedTypeName().copy(nullable = true)) {
                    addModifiers(KModifier.PRIVATE)
                    mutable(true)
                    initializer("null")
                }
            }
            edgeForeignKeys.filter { it.required }.forEach { foreignKey ->
                property(
                    foreignKey.propertyName.stagingFieldName(),
                    foreignKey.idType.toTypeName().copy(nullable = true),
                ) {
                    addModifiers(KModifier.PRIVATE)
                    mutable(true)
                    initializer("null")
                }
            }
            addProperties(allFields.map { buildDraftProperty(entityClass, it) })
            addProperties(edgeForeignKeys.map { buildDraftEdgeForeignKeyProperty(entityClass, it) })
            addFunction(buildIsSetFunction(entityClass))
        }

        return kotlinFile(packageName, className) {
            addAnnotation(entktInternalFileOptIn())
            addType(typeSpec)
        }
    }

    private fun buildDraftProperty(entityClass: ClassName, field: Field): PropertySpec {
        val type = field.resolvedTypeName().copy(nullable = field.nullable)
        return property(field.apiName, type) {
            mutable(true)
            if (field.nullable) {
                initializer("null")
            } else {
                getter {
                    statement(
                        "return checkNotNull(%L) { %S }",
                        field.apiName.stagingFieldName(),
                        "${field.apiName} is not set in this create",
                    )
                }
            }
            setter {
                parameter("value", type)
                statement("%L = value", if (field.nullable) "field" else field.apiName.stagingFieldName())
                statement("assignedFields.mark(%T.%L)", entityClass, field.apiName)
            }
            field.comment?.let { addKdoc("%L", it) }
        }
    }

    private fun buildDraftEdgeForeignKeyProperty(entityClass: ClassName, foreignKey: EdgeForeignKey): PropertySpec {
        val type = foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required)
        return property(foreignKey.propertyName, type) {
            mutable(true)
            if (foreignKey.required) {
                getter {
                    statement(
                        "return checkNotNull(%L) { %S }",
                        foreignKey.propertyName.stagingFieldName(),
                        "${foreignKey.propertyName} is not set in this create",
                    )
                }
            } else {
                initializer("null")
            }
            foreignKey.comment?.let { addKdoc("%L", it) }
            setter {
                parameter("value", type)
                statement(
                    "%L = value",
                    if (foreignKey.required) foreignKey.propertyName.stagingFieldName() else "field",
                )
                statement("assignedFields.mark(%T.%L)", entityClass, foreignKey.propertyName)
            }
        }
    }

    private fun buildIsSetFunction(entityClass: ClassName): FunSpec =
        function("isSet", returnType = BOOLEAN) {
            parameter(
                "column",
                ClassName("entkt.query", "ColumnReference").parameterizedBy(entityClass),
            )
            statement("return column in assignedFields")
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
