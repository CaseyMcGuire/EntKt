@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.codegen.validation.SchemaValidationResult
import entkt.runtime.driver.RequiredOneConstraint
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class HasOneRequiredTest {
    private class Owner : EntSchema("owners", clientName = "owners") {
        override val id = EntId.long()
        val profile by hasOne<Profile>().required()
        val preferences by hasOne<Preferences>().required()
        val optionalProfile by hasOne<Profile>()
    }

    private class Profile : EntSchema("profiles", clientName = "profiles") {
        override val id = EntId.long()
        val ownerKey by long("owner_ref")
        val owner by belongsTo<Owner>("owner_ref").field(ownerKey).uniqueIndex().inverse(Owner::profile)
        val optionalOwner by belongsTo<Owner>("optional_owner_ref").nullable().uniqueIndex()
            .inverse(Owner::optionalProfile)
    }

    private class Preferences : EntSchema("preferences", clientName = "preferences") {
        override val id = EntId.long()
        val owner by belongsTo<Owner>("owner_key").uniqueIndex().inverse(Owner::preferences)
    }

    private fun inputs() = listOf(Owner(), Profile(), Preferences())

    private class Manager : EntSchema("managers", clientName = "managers") {
        override val id = EntId.long()
    }

    private class Account : EntSchema("accounts", clientName = "accounts") {
        override val id = EntId.long()
        val profile by hasOne<AccountProfile>().required()

        // Declares the name EntKt derives for the reverse key of `profile`.
        val manager by belongsTo<Manager>("manager_id", constraintName = "required_one_accounts_profile")
    }

    private class AccountProfile : EntSchema("account_profiles", clientName = "accountProfiles") {
        override val id = EntId.long()
        val account by belongsTo<Account>("account_id").uniqueIndex().inverse(Account::profile)
    }

    @Test
    fun `validation reports a foreign key named like the reverse key of a required hasOne`() {
        val result = SchemaInspector.validate(listOf(Manager(), Account(), AccountProfile()))

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Table 'accounts' would have 2 constraints named 'required_one_accounts_profile': " +
                "the foreign key on manager_id and the reverse key of required hasOne 'profile'",
        )
    }

    private val expected = listOf(
        RequiredOneConstraint("profile", "profiles", "owner_ref"),
        RequiredOneConstraint("preferences", "preferences", "owner_key"),
    )

    @Test
    fun `migration metadata adds constraints without adding owner columns`() {
        val schemas = EntitySchemaBuilder.buildEntitySchemas(inputs())
        val owner = schemas.single { it.tableName == "owners" }
        assertEquals(listOf("id"), owner.columns.map { it.name })
        assertEquals(expected, owner.requiredOneConstraints)
        assertEquals(emptyList(), schemas.single { it.tableName == "profiles" }.requiredOneConstraints)
    }

    @Test
    fun `compiled generated metadata matches the migration schema`() {
        val generated = EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generateFileSpecs(inputs())
        val application = SourceFile.kotlin(
            "Application.kt",
            """
            package com.example.app
            import com.example.ent.Owner
            import entkt.runtime.driver.RequiredOneConstraint

            fun constraints(): List<RequiredOneConstraint> = Owner.SCHEMA.requiredOneConstraints
            """.trimIndent(),
        )
        val result = compileSources(generated.toCompileTestSources() + application)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        assertEquals(
            expected,
            result.classLoader.loadClass("com.example.app.ApplicationKt").getMethod("constraints").invoke(null),
        )
    }

    private class MissingInverse : EntSchema("missing_inverse", clientName = "missingInverse") {
        override val id = EntId.long()
        val profile by hasOne<UnlinkedProfile>().required()
    }

    private class UnlinkedProfile : EntSchema("unlinked_profiles", clientName = "unlinkedProfiles") {
        override val id = EntId.long()
    }

    @Test
    fun `required hasOne cannot silently omit a missing inverse`() {
        val error = assertFailsWith<IllegalStateException> {
            EntitySchemaBuilder.buildEntitySchemas(listOf(MissingInverse(), UnlinkedProfile()))
        }
        assertContains(error.message!!, "no belongsTo edge on 'UnlinkedProfile' names it as its inverse")
    }

    private class NonUniqueOwner : EntSchema("non_unique_owners", clientName = "nonUniqueOwners") {
        override val id = EntId.long()
        val profile by hasOne<NonUniqueProfile>().required()
    }

    private class NonUniqueProfile : EntSchema("non_unique_profiles", clientName = "nonUniqueProfiles") {
        override val id = EntId.long()
        val owner by belongsTo<NonUniqueOwner>("owner_id").inverse(NonUniqueOwner::profile)
    }

    @Test
    fun `required hasOne still requires a unique inverse FK`() {
        val error = assertFailsWith<IllegalStateException> {
            EntitySchemaBuilder.buildEntitySchemas(listOf(NonUniqueOwner(), NonUniqueProfile()))
        }
        assertContains(error.message!!, "must have .uniqueIndex()")
    }
}
