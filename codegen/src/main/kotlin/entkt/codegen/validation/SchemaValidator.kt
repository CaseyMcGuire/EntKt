package entkt.codegen.validation

import entkt.schema.EntSchema

/** Decides whether a set of schemas is valid for code generation and migrations. */
object SchemaValidator {

    /** Resolving edges looks schemas up by class and reads their declarations, so these must hold first. */
    internal val rulesBeforeResolvingEdges: List<SchemaValidationRule> = listOf(
        NamedSchemaClassRule,
        UniqueSchemaClassRule,
        FieldEdgeAndIndexDeclarationRule,
    )

    internal val rules: List<SchemaValidationRule> = listOf(
        UniqueEntityNameRule,
        UniqueTableNameRule,
        RelationNameRule,
        UniqueColumnNameRule,
        BackingFieldTypeRule,
        BackingFieldNullabilityRule,
        BackingFieldUniquenessRule,
        OneEdgePerBackingFieldRule,
        NoUpdateDefaultOnImmutableFieldRule,
        FiniteDefaultRule,
        NoSetNullOnRequiredEdgeRule,
        NoEmptyIndexRule,
        NoIdOnlyIndexRule,
        NoJsonIndexColumnRule,
        NoUniqueVectorIndexRule,
        NoDuplicateIndexRule,
        RequiredInverseEdgeRule,
        SingleInverseEdgeRule,
        ManyToManyDistinctEdgesRule,
        ManyToManyWriteModelRule,
        ManyToManyOrientationRule,
        ThroughLinkJunctionTwoEdgesRule,
        ThroughLinkJunctionNoPayloadRule,
        ThroughLinkJunctionRequiredEdgesRule,
        ThroughLinkJunctionNoWriteModifiersRule,
        ThroughLinkJunctionCascadeDeleteRule,
        ThroughLinkJunctionNoUniqueEdgeRule,
        ThroughLinkJunctionGeneratedIdRule,
        ThroughLinkJunctionUniquePairIndexRule,
        ThroughLinkJunctionNoSingleColumnUniqueIndexRule,
        ThroughLinkJunctionSourceLeadingIndexRule,
        IdentifierLengthRule,
        NamedIndexEligibilityRule,
        UniqueIndexAccessorNameRule,
        NamedIndexDistinctColumnsRule,
        UniqueIndexStageClassNameRule,
        UniqueIndexStageMethodNameRule,
        NoRangeColumnNamedQueryRule,
        ConstraintNameRule,
        MemberCollisionRule,
        ReservedClientNameRule,
        UniqueClientNameRule,
        ShadowedKotlinNameRule,
        ReservedClientTypeNameRule,
    )

    /** Applies every rule to [schemas] and returns every reason they are not valid. */
    fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        // Each step needs the ones before it to pass, so validation stops at the first that fails.
        val resultBeforeResolvingEdges = applyRules(rulesBeforeResolvingEdges, schemas)
        if (resultBeforeResolvingEdges is SchemaValidationResult.Invalid) {
            return resultBeforeResolvingEdges
        }
        val edgeResolutionResult = resolveEdges(schemas)
        if (edgeResolutionResult is SchemaValidationResult.Invalid) {
            return edgeResolutionResult
        }
        return applyRules(rules, schemas)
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

    private fun applyRules(rules: List<SchemaValidationRule>, schemas: List<EntSchema>): SchemaValidationResult =
        mergeResults(rules.map { rule -> applyRule(rule, schemas) })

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
        // A cause can be reported more than once in the same words.
        return SchemaValidationResult.fromReasons(reasons.distinct())
    }

    /**
     * Points each schema's edges at their targets among [schemas].
     * It changes the schemas, so it is a step of its own and not a rule.
     */
    private fun resolveEdges(schemas: List<EntSchema>): SchemaValidationResult {
        try {
            EntSchema.resolveEdges(schemas)
        } catch (e: Exception) {
            return SchemaValidationResult.Invalid(listOf(e.message ?: e.toString()))
        }

        return SchemaValidationResult.Valid
    }
}
