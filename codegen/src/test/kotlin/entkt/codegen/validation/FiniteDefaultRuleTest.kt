package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FiniteDefaultRuleTest {

    /** A schema whose two defaults each test supplies. */
    private class Measurement(
        ratioDefault: Double,
        scaleDefault: Float,
    ) : EntSchema("measurements", clientName = "measurements") {
        override val id = EntId.long()
        val ratio by double("ratio").default(ratioDefault)
        val scale by float("scale").default(scaleDefault)
    }

    @Test
    fun `finite defaults are valid`() {
        val result = FiniteDefaultRule.validate(Measurement(ratioDefault = 1.5, scaleDefault = 0.5f))

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a NaN double default is reported`() {
        val result = FiniteDefaultRule.validate(Measurement(ratioDefault = Double.NaN, scaleDefault = 0.5f))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Measurement': field 'ratio' default must be a finite number, got NaN",
        )
    }

    @Test
    fun `an infinite double default is reported`() {
        val result = FiniteDefaultRule.validate(
            Measurement(ratioDefault = Double.POSITIVE_INFINITY, scaleDefault = 0.5f),
        )

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "field 'ratio' default must be a finite number, got Infinity")
    }

    @Test
    fun `an infinite float default is reported`() {
        val result = FiniteDefaultRule.validate(
            Measurement(ratioDefault = 1.5, scaleDefault = Float.NEGATIVE_INFINITY),
        )

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(result.reasons.single(), "field 'scale' default must be a finite number, got -Infinity")
    }
}
