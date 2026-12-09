package entkt.codegen.validation

import entkt.schema.EntSchema

/** Each field, edge and index must be declared in a form entkt can generate from. */
internal object FieldEdgeAndIndexDeclarationRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult =
        SchemaValidationResult.fromReasons(schema.findDeclarationProblems())
}
