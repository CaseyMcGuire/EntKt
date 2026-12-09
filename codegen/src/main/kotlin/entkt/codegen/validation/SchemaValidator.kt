package entkt.codegen.validation

import entkt.schema.EntSchema
import kotlin.reflect.KClass

/** Decides whether a set of schemas is valid for code generation and migrations. */
object SchemaValidator {

    private val rules: List<SchemaValidationRule> = listOf(
        UniqueSchemaNameRule,
        RelationNameRule,
        ManyToManyOrientationRule,
        ThroughLinkJunctionRule,
        ColumnMetadataRule,
        IdentifierLengthRule,
        EdgeJoinRule,
        IndexHelperRule,
        ConstraintNameRule,
        MemberCollisionRule,
        ClientNameRule,
        ShadowedKotlinNameRule,
        ReservedClientTypeNameRule,
    )

    /** Applies every rule to [schemas] and returns every reason they are not valid. */
    fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        // Each of these four steps stops validation when it fails: the rules after them need
        // named schemas, one per class, whose edges point at each other.
        val namedSchemaClassResult = applyRule(NamedSchemaClassRule, schemas)
        if (namedSchemaClassResult is SchemaValidationResult.Invalid) {
            return namedSchemaClassResult
        }
        val uniqueSchemaClassResult = applyRule(UniqueSchemaClassRule, schemas)
        if (uniqueSchemaClassResult is SchemaValidationResult.Invalid) {
            return uniqueSchemaClassResult
        }
        val finalizationResult = finalizeSchemas(schemas)
        if (finalizationResult is SchemaValidationResult.Invalid) {
            return finalizationResult
        }
        val edgeTargetResult = applyRule(EdgeTargetRule, schemas)
        if (edgeTargetResult is SchemaValidationResult.Invalid) {
            return edgeTargetResult
        }
        return mergeResults(rules.map { rule -> applyRule(rule, schemas) })
    }

    /** Throws one error listing every reason when [schemas] are not valid. */
    internal fun validateOrThrow(schemas: List<EntSchema>) {
        val result = validate(schemas)
        if (result is SchemaValidationResult.Invalid) {
            error(
                "Schema validation failed:\n" +
                    result.reasons.joinToString("\n") { "  - $it" },
            )
        }
    }

    private fun applyRule(rule: SchemaValidationRule, schemas: List<EntSchema>): SchemaValidationResult = when (rule) {
        is SchemaValidationRule.PerSchema -> applyRuleToEachSchema(rule, schemas)
        is SchemaValidationRule.AcrossSchemas -> rule.validate(schemas)
    }

    private fun applyRuleToEachSchema(
        rule: SchemaValidationRule.PerSchema,
        schemas: List<EntSchema>,
    ): SchemaValidationResult = mergeResults(schemas.map { schema -> rule.validate(schema) })

    private fun mergeResults(results: List<SchemaValidationResult>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        for (result in results) {
            if (result is SchemaValidationResult.Invalid) {
                reasons.addAll(result.reasons)
            }
        }
        // Two rules, or one rule on two schemas, can report one cause in the same words.
        return SchemaValidationResult.fromReasons(reasons.distinct())
    }

    /**
     * Finalizes the schemas that are not finalized yet, which links each edge to its target.
     * It changes the schemas, so it is a step of its own and not a rule.
     */
    private fun finalizeSchemas(schemas: List<EntSchema>): SchemaValidationResult {
        val registry: Map<KClass<out EntSchema>, EntSchema> = schemas.associate { it::class to it }
        for (schema in schemas) {
            if (schema.isFinalized) {
                continue
            }
            try {
                schema.finalize(registry)
            } catch (e: Exception) {
                // A failed finalization leaves the schemas half-linked, so the rest are not attempted.
                return SchemaValidationResult.Invalid(listOf(e.message ?: e.toString()))
            }
        }
        return SchemaValidationResult.Valid
    }
}
