package entkt.codegen

import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.CreateCallbacksGenerator
import entkt.codegen.mutation.CreateDraftGenerator
import entkt.codegen.validation.SchemaValidationResult
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Session : EntSchema("sessions", clientName = "sessions") {
    override val id = EntId.string()
    val token by string("token")
}

private class CreateEvent : EntSchema("events", clientName = "createEvents") {
    override val id = EntId.int()
    val title by string("title")
    val createdAt by instant("created_at").defaultNow().immutable()
}

private enum class CreateStatus { LOW, MEDIUM, HIGH }

private class DefaultedCreateEnum : EntSchema(
    "defaulted_enum_entities",
    clientName = "defaultedCreateEnums",
) {
    override val id = EntId.int()
    val priority by enum<CreateStatus>("priority").default(CreateStatus.LOW)
}

/** Each constant has a body, so Kotlin gives each its own class. */
private enum class CreatePlan {
    FREE { override val seatLimit = 1 },
    TEAM { override val seatLimit = 50 };

    abstract val seatLimit: Int
}

private class PlanDefaultedCreate : EntSchema("plan_defaulted_entities", clientName = "planDefaultedCreates") {
    override val id = EntId.int()
    val plan by enum<CreatePlan>("plan").default(CreatePlan.FREE)
}

class ValidatedEntity : EntSchema("validated_entities", clientName = "validatedEntities") {
    override val id = EntId.int()
    val name by string("name")
    val age by int("age")
    val nickname by string("nickname").nullable()
    val code by string("code")
}

class CreateGeneratorTest {
    private val draftGenerator = CreateDraftGenerator("com.example.ent")
    private val callbacksGenerator = CreateCallbacksGenerator("com.example.ent", TEST_VIEWER)

    @Test
    fun `generates a state-only create draft with assignment tracking`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))

        val output = draftGenerator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        assertTrue(output.contains("class CarCreateDraft"), output)
        assertTrue(output.contains("CreateMutationDraft<Car>"), output)
        assertTrue(output.contains("var model: String\n"), output)
        assertTrue(output.contains("assignedFields.mark(Car.model)"), output)
        assertTrue(output.contains("fun isSet(column: ColumnReference<Car>)"), output)
        assertTrue(output.contains("@EntktDsl"), output)
    }

    @Test
    fun `draft does not own clients lifecycle configuration or save terminals`() {
        val car = Car()
        EntSchema.resolveEdges(listOf(car, User()))

        val output = draftGenerator.generateFileSpec(EntityGenerationSpec.from(car)).toString()

        assertTrue(!output.contains("EntClient"), output)
        assertTrue(!output.contains("MutationExecutor"), output)
        assertTrue(!output.contains("beforeSaveHooks"), output)
        assertTrue(!output.contains("fun save("), output)
        assertTrue(!output.contains("CreateMutationInput"), output)
    }

    @Test
    fun `required inputs remain checked but policy field rules are not generated`() {
        val schema = ValidatedEntity()
        EntSchema.resolveEdges(listOf(schema))

        val requiredInputValidation = requiredInputViolations(schema)
            .replace("\\s+".toRegex(), " ")
        val generatedFunction = buildWriteCandidate(schema)
        val output = generatedFunction
            .replace("\\s+".toRegex(), " ")
        val fieldValidation = fieldViolations(schema)
            .replace("\\s+".toRegex(), " ")

        assertTrue(
            requiredInputValidation.contains(
                "if (state.name.entkt.runtime.mutation.orElse(null) == null) return listOf(entkt.runtime.result.ValidationViolation(\"name is required\", field = \"name\"))",
            ),
            requiredInputValidation,
        )
        assertTrue(output.contains("val _entktValueName = checkNotNull(state.name.entkt.runtime.mutation.orElse(null))"), output)
        assertTrue(!output.contains("\"name is required\", field = \"name\""), output)
        assertTrue(!output.contains("ValidationViolation"), output)
        assertTrue(!output.contains("CreatePreparation"), output)
        assertTrue(output.contains("PreparedCreate<"), output)
        assertTrue(fieldValidation.contains("= emptyList()"), fieldValidation)
        assertTrue(!fieldValidation.contains("candidate."), fieldValidation)
        assertTrue(output.indexOf("val _entktValueName") < output.indexOf("val values:"), output)
        assertTrue(!generatedFunction.contains(Regex("return\\s*\\n")), generatedFunction)
    }

    @Test
    fun `defaults distinguish an omitted field from explicit null`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))

        val output = buildWriteCandidate(user)
            .replace("\\s+".toRegex(), " ")

        assertTrue(
            output.contains(
                "val _entktValueActive = if (state.active is entkt.runtime.mutation.FieldPatch.Set) checkNotNull(state.active.value)",
            ),
            output,
        )
        assertTrue(output.contains("else true"), output)
    }

    @Test
    fun `time and enum defaults retain their typed expressions`() {
        val event = CreateEvent()
        val enumSchema = DefaultedCreateEnum()
        EntSchema.resolveEdges(listOf(event, enumSchema))

        val eventOutput = buildWriteCandidate(event)
        val enumOutput = buildWriteCandidate(enumSchema)

        assertTrue(eventOutput.contains("Instant.now()"), eventOutput)
        assertTrue(enumOutput.contains("CreateStatus.LOW"), enumOutput)
        assertTrue(enumOutput.contains("_entktValuePriority.name"), enumOutput)
    }

    @Test
    fun `an enum constant with its own body works as a default`() {
        val schema = PlanDefaultedCreate()

        val validation = SchemaInspector.validate(listOf(schema))
        val output = buildWriteCandidate(schema)

        assertEquals(SchemaValidationResult.Valid, validation)
        assertTrue(output.contains("CreatePlan.FREE"), output)
    }

    @Test
    fun `explicit ids live on the draft and enter the storage row`() {
        val session = Session()
        EntSchema.resolveEdges(listOf(session))

        val draft = draftGenerator.generateFileSpec(EntityGenerationSpec.from(session)).toString()
        val generatedFunction = buildWriteCandidate(session)

        assertTrue(draft.contains("class SessionCreateDraft @EntktInternal constructor("), draft)
        assertTrue(draft.contains("@property:EntktInternal"), draft)
        assertTrue(draft.contains("internal val id: String,"), draft)
        assertTrue(generatedFunction.contains("\"id\" to originalDraft.id"), generatedFunction)
    }

    private fun buildWriteCandidate(schema: EntSchema): String =
        callbacksGenerator.buildBuildWriteCandidateFunction(EntityGenerationSpec.from(schema)).toString()

    private fun requiredInputViolations(schema: EntSchema): String =
        callbacksGenerator.buildRequiredInputViolationsFunction(EntityGenerationSpec.from(schema)).toString()

    private fun fieldViolations(schema: EntSchema): String =
        callbacksGenerator.buildCreateFieldViolationsFunction(EntityGenerationSpec.from(schema)).toString()
}
