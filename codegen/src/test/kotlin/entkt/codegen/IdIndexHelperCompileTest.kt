@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package entkt.codegen

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import entkt.schema.EntId
import entkt.schema.EntSchema
import java.lang.reflect.InvocationTargetException
import kotlin.test.Test
import kotlin.test.assertEquals

class IdIndexHelperCompileTest {
    private class Chat : EntSchema("chats", clientName = "chats") {
        override val id = EntId.long()
    }

    private class Message : EntSchema("messages", clientName = "messages") {
        override val id = EntId.long()
        val chat by belongsTo<Chat>("chat_id")
        val byChatAndId by index("idx_messages_chat_id_id", chat.fk, id)
    }

    // A UUID id is ordered, so its stage offers equality and a range block.
    private class Token : EntSchema("tokens", clientName = "tokens") {
        override val id = EntId.uuid()
        val tenantId by long("tenant_id")
        val byTenant = index("idx_tokens_tenant_id_id", tenantId, id)
    }

    private val probe = SourceFile.kotlin(
        "Probe.kt",
        """
        @file:OptIn(entkt.query.EntktInternal::class)
        package com.example.app

        import com.example.ent.*
        import entkt.runtime.driver.NoopDriver
        import kotlin.test.assertEquals

        fun buildsIdPredicates() {
            val client = EntClient(NoopDriver)

            // Keyset pagination within one chat: rows before a cursor id.
            val beforeCursor: MessageQuery = client.messages.indexes.chatId(7L).id { lt(100L) }.query()
            assertEquals(
                listOf(Message.chatId.eq(7L), Message.id.lt(100L)),
                beforeCursor.captureEntityQuery().predicates,
            )

            val chained: MessageIndexes.ChatIdId = client.messages.indexes.chatId(7L).id(42L)
            val named: MessageIndexes.ChatIdId = client.messages.indexes.byChatAndId(chatId = 7L, id = 42L)
            val expected = listOf(Message.chatId.eq(7L), Message.id.eq(42L))
            assertEquals(expected, chained.query().captureEntityQuery().predicates)
            assertEquals(expected, named.query().captureEntityQuery().predicates)

            val tokenId = java.util.UUID(0L, 1L)
            val token: TokenIndexes.TenantIdId = client.tokens.indexes.tenantId(1L).id(tokenId)
            assertEquals(
                listOf(Token.tenantId.eq(1L), Token.id.eq(tokenId)),
                token.query().captureEntityQuery().predicates,
            )

            // Keyset pagination by a UUID id: rows after a cursor id, in id order.
            val afterCursor: TokenQuery = client.tokens.indexes.tenantId(1L).id { gt(tokenId) }.query {
                orderBy(Token.id.asc())
            }
            assertEquals(
                listOf(Token.tenantId.eq(1L), Token.id.gt(tokenId)),
                afterCursor.captureEntityQuery().predicates,
            )
            assertEquals(listOf(Token.id.asc()), afterCursor.captureEntityQuery().orderBy)

            val descending = client.tokens.query {
                where(Token.id lte tokenId)
                orderBy(Token.id.desc())
            }.captureEntityQuery()
            assertEquals(listOf(Token.id.lte(tokenId)), descending.predicates)
            assertEquals(listOf(Token.id.desc()), descending.orderBy)
        }
        """.trimIndent(),
    )

    @Test
    fun `helpers for an index that includes the id compile and filter on the id column`() {
        val schemas = listOf(Chat(), Message(), Token())
        val registry = schemas.associateBy { it::class }
        schemas.forEach { it.finalize(registry) }
        val generated = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
            .generate(schemas.map(::SchemaInput)).toCompileTestSources()

        val result = compileSources(generated + probe)

        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        try {
            result.classLoader.loadClass("com.example.app.ProbeKt").getMethod("buildsIdPredicates").invoke(null)
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    }
}
