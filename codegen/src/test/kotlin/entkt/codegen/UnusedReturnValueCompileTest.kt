@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compiles application code against generated code and checks which dropped values the compiler reports. */
class UnusedReturnValueCompileTest {

    private class Account : EntSchema("accounts", clientName = "accounts") {
        override val id = EntId.long()
        val name by string("name").uniqueIndex()
        val labels by json<List<String>>("labels").nullable()
    }

    /** The caller assigns its id, and it has an edge to [Account]. */
    private class Session : EntSchema("sessions", clientName = "sessions") {
        override val id = EntId.string()
        val account by belongsTo<Account>("account_id")
    }

    @Test
    fun `a dropped mutation result is reported`() {
        val result = compile(
            """
            fun dropped(client: EntClient, viewer: ViewerContext<AppViewer>) {
                client.accounts.create { name = "Ann" }.save(viewer)
                client.accounts.create { name = "Ann" }.saveAndLoad(viewer)
                client.accounts.createMany(viewer, { name = "Ann" })
                client.accounts.deleteById(viewer, 1L)
                client.accounts.deleteMany(viewer, Account.name eq "Ann")
            }
            """.trimIndent(),
        )

        val expectedFunctionNames = listOf("save", "saveAndLoad", "createMany", "deleteById", "deleteMany")
        assertEquals(expectedFunctionNames, findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a dropped read result is reported`() {
        val result = compile(
            """
            fun dropped(client: EntClient, viewer: ViewerContext<AppViewer>) {
                client.accounts.findById(viewer, 1L)
                client.accounts.query().all(viewer)
                client.accounts.query().firstOrNull(viewer)
            }
            """.trimIndent(),
        )

        assertEquals(listOf("findById", "all", "firstOrNull"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a result that is checked or kept is not reported`() {
        val result = compile(
            """
            fun checked(client: EntClient, viewer: ViewerContext<AppViewer>): Account? {
                client.accounts.create { name = "Ann" }.save(viewer).getOrThrow()
                client.accounts.deleteById(viewer, 1L).getOrThrow()
                val saved = client.accounts.create { name = "Bo" }.saveAndLoad(viewer)
                println(saved)
                return client.accounts.findById(viewer, 1L).getOrThrow()
            }
            """.trimIndent(),
        )

        assertEquals(emptyList(), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a mutation that is built and never saved is reported`() {
        val result = compile(
            """
            fun neverSaved(client: EntClient) {
                client.accounts.create { name = "Ann" }
                client.sessions.create("session-1") { accountId = 1L }
                client.accounts.update(1L) { name = "Bo" }
            }
            """.trimIndent(),
        )

        assertEquals(listOf("create", "create", "update"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `in a transaction a result without orRollback is reported`() {
        val result = compile(
            """
            fun unchecked(client: EntClient, viewer: ViewerContext<AppViewer>) {
                client.withTransaction { tx ->
                    tx.accounts.create { name = "Ann" }.save(viewer)
                    tx.accounts.query().forUpdate().firstOrNull(viewer)
                    tx.accounts.findById(viewer, 1L)
                    Unit
                }.getOrThrow()
            }
            """.trimIndent(),
        )

        assertEquals(listOf("save", "firstOrNull", "findById"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `in a transaction a result with orRollback is not reported`() {
        val result = compile(
            """
            fun checked(client: EntClient, viewer: ViewerContext<AppViewer>) {
                client.withTransaction { tx ->
                    tx.accounts.create { name = "Ann" }.save(viewer).orRollback()
                    tx.accounts.query().forUpdate().firstOrNull(viewer).orRollback()
                    tx.accounts.findById(viewer, 1L).orRollback()
                    Unit
                }.getOrThrow()
            }
            """.trimIndent(),
        )

        assertEquals(emptyList(), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a query builder call whose new query is dropped is reported`() {
        val result = compile(
            """
            fun unchanged(client: EntClient) {
                val query = client.accounts.query()
                query.where(Account.name eq "Ann")
                query.orderBy(Account.name.asc())
                query.limit(1)
                query.offset(1)
                val lockingQuery = query.forUpdate()
                lockingQuery.skipLocked()
            }
            """.trimIndent(),
        )

        val expectedFunctionNames = listOf("where", "orderBy", "limit", "offset", "skipLocked")
        assertEquals(expectedFunctionNames, findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `calls that change their receiver are not reported`() {
        val result = compile(
            """
            fun configured(client: EntClient, viewer: ViewerContext<AppViewer>): List<Account> {
                val pending = client.accounts.create { name = "Ann" }
                pending.configure { name = "Bo" }
                pending.save(viewer).getOrThrow()
                client.sessions.query { loadAccount() }.all(viewer).getOrThrow()
                return client.accounts.query {
                    where(Account.name eq "Bo")
                    orderBy(Account.name.asc())
                    limit(1)
                }.all(viewer).getOrThrow()
            }
            """.trimIndent(),
        )

        assertEquals(emptyList(), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a dropped transaction result is reported`() {
        val result = compile(
            """
            fun dropped(client: EntClient, viewer: ViewerContext<AppViewer>) {
                client.withTransaction { tx ->
                    tx.accounts.create { name = "Ann" }.save(viewer).orRollback()
                }
            }
            """.trimIndent(),
        )

        assertEquals(listOf("withTransaction"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a mutation that is built from required values and never saved is reported`() {
        val result = compile(
            """
            fun neverSaved(client: EntClient) {
                client.accounts.create(name = "Ann")
                client.sessions.create(id = "session-1", accountId = 1L)
            }
            """.trimIndent(),
        )

        assertEquals(listOf("create", "create"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a dropped read through the read-only client or an index helper is reported`() {
        val result = compile(
            """
            fun dropped(client: EntClient, readClient: ReadOnlyEntClient, viewer: ViewerContext<AppViewer>) {
                readClient.accounts.findById(viewer, 1L)
                client.accounts.indexes.name("Ann").find(viewer)
            }
            """.trimIndent(),
        )

        assertEquals(listOf("findById", "find"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a generated query call whose new query is dropped is reported`() {
        val result = compile(
            """
            fun unchanged(client: EntClient, readClient: ReadOnlyEntClient) {
                client.accounts.query { where(Account.name eq "Ann") }
                readClient.accounts.query { where(Account.name eq "Ann") }
                val query = client.accounts.query()
                query.configure { limit(1) }
                query.forUpdate()
                client.accounts.indexes.name("Ann")
            }
            """.trimIndent(),
        )

        val expectedFunctionNames = listOf("query", "query", "configure", "forUpdate", "name")
        assertEquals(expectedFunctionNames, findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a predicate or order field that is built and dropped is reported`() {
        val result = compile(
            """
            fun unfilteredAccounts(client: EntClient) = client.accounts.query {
                Account.name eq "Ann"
                (Account.name eq "Ann") and (Account.name neq "Bo")
                Account.labels.isNull()
                Account.name.asc()
            }

            fun unfilteredSessions(client: EntClient) = client.sessions.query {
                Session.account.exists()
            }
            """.trimIndent(),
        )

        assertEquals(listOf("eq", "and", "isNull", "asc", "exists"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a privacy decision that is built and not returned is reported`() {
        val result = compile(
            """
            val blockedByName = PrivacyRule<AppViewer, EntRuleClient, Account> { _, account ->
                if (account.name == "blocked") {
                    PrivacyDecision.Deny("blocked")
                }
                PrivacyDecision.Allow
            }
            """.trimIndent(),
        )

        assertEquals(listOf("Deny"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a validation decision that is built and not returned is reported`() {
        val result = compile(
            """
            val nameIsNotBlank = ValidationRule<EntRuleClient, Account> { _, account ->
                if (account.name.isBlank()) {
                    ValidationDecision.Invalid("name is blank")
                }
                ValidationDecision.Valid
            }
            """.trimIndent(),
        )

        assertEquals(listOf("Invalid"), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a decision that a rule returns is not reported`() {
        val result = compile(
            """
            val blockedByName = PrivacyRule<AppViewer, EntRuleClient, Account> { _, account ->
                if (account.name == "blocked") {
                    PrivacyDecision.Deny("blocked")
                } else {
                    PrivacyDecision.Allow
                }
            }

            val nameIsNotBlank = ValidationRule<EntRuleClient, Account> { _, account ->
                if (account.name.isBlank()) {
                    ValidationDecision.Invalid("name is blank")
                } else {
                    ValidationDecision.Valid
                }
            }
            """.trimIndent(),
        )

        assertEquals(emptyList(), findUnusedReturnValueFunctionNames(result))
    }

    @Test
    fun `a dropped schema validation result is reported`() {
        val result = compile(
            """
            fun validated(schemas: List<entkt.schema.EntSchema>) {
                entkt.codegen.SchemaInspector.validate(schemas)
            }
            """.trimIndent(),
        )

        assertEquals(listOf("validate"), findUnusedReturnValueFunctionNames(result))
    }

    /** Compiles [declarations] as application code beside the code generated for [Account] and [Session]. */
    private fun compile(declarations: String): JvmCompilationResult {
        val schemas = listOf(Account(), Session())
        val generatedFileSpecs = EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generateFileSpecs(schemas)
        val application = SourceFile.kotlin(
            "Application.kt",
            """
            package com.example.app

            import com.example.auth.AppViewer
            import com.example.ent.*
            import entkt.runtime.privacy.PrivacyDecision
            import entkt.runtime.privacy.PrivacyRule
            import entkt.runtime.privacy.ViewerContext
            import entkt.runtime.rule.EntRuleClient
            import entkt.runtime.validation.ValidationDecision
            import entkt.runtime.validation.ValidationRule

            $declarations
            """.trimIndent(),
        )

        return compileSources(generatedFileSpecs.toCompileTestSources() + application)
    }

    /** The function named in each "Unused return value" warning, in the order the compiler reported them. */
    private fun findUnusedReturnValueFunctionNames(result: JvmCompilationResult): List<String> {
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)

        val warningPattern = Regex("""Unused return value of '([^']+)'""")
        return warningPattern.findAll(result.messages).map { match -> match.groupValues[1] }.toList()
    }
}
