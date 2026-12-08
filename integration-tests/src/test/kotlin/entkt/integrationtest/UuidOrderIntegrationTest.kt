package entkt.integrationtest

import entkt.integrationtest.ent.Conversation
import entkt.integrationtest.ent.EntClient
import entkt.integrationtest.support.PostgresTestBase
import entkt.query.Predicate
import entkt.runtime.query.AggregateFunction
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Pins the order PostgreSQL gives UUIDs, which is by bytes and not the order of `UUID.compareTo`. */
class UuidOrderIntegrationTest : PostgresTestBase() {
    private companion object {
        /**
         * Four ids in the database's ascending order. The first two differ in the top bit of their
         * second half and the last two in the top bit of their first half, which are the bits
         * `UUID.compareTo` reads as a sign.
         */
        val DATABASE_ORDER: List<UUID> = listOf(
            UUID.fromString("00000000-0000-4000-7fff-ffffffffffff"),
            UUID.fromString("00000000-0000-4000-8000-000000000000"),
            UUID.fromString("7fffffff-ffff-4fff-8fff-ffffffffffff"),
            UUID.fromString("80000000-0000-4000-8000-000000000000"),
        )

        val MONDAY: Instant = Instant.parse("2026-01-05T09:00:00Z")
        val TUESDAY: Instant = Instant.parse("2026-01-06T09:00:00Z")
    }

    /** Insert the four ids in an order that is neither the database's nor Kotlin's. */
    private fun clientWithConversations(): EntClient {
        val client = EntClient(resetAndDriver())
        client.conversations.createMany(testViewerContext,
            { publicId = DATABASE_ORDER[2]; updatedAt = TUESDAY },
            { publicId = DATABASE_ORDER[0]; updatedAt = MONDAY },
            { publicId = DATABASE_ORDER[3]; updatedAt = TUESDAY },
            { publicId = DATABASE_ORDER[1]; updatedAt = TUESDAY },
        ).getOrThrow()
        return client
    }

    private fun EntClient.publicIdsMatching(vararg predicates: Predicate<Conversation>): List<UUID> =
        conversations.query {
            predicates.forEach { where(it) }
            orderBy(Conversation.publicId.asc())
        }.all(testViewerContext).getOrThrow().map { it.publicId }

    @Test
    fun `a uuid column sorts by bytes and not as UUID compareTo does`() {
        val client = clientWithConversations()

        val ascending = client.conversations.query { orderBy(Conversation.publicId.asc()) }
            .all(testViewerContext).getOrThrow().map { it.publicId }
        val descending = client.conversations.query { orderBy(Conversation.publicId.desc()) }
            .all(testViewerContext).getOrThrow().map { it.publicId }

        assertEquals(DATABASE_ORDER, ascending)
        assertEquals(DATABASE_ORDER.reversed(), descending)
        assertEquals(
            listOf(DATABASE_ORDER[3], DATABASE_ORDER[1], DATABASE_ORDER[0], DATABASE_ORDER[2]),
            ascending.sorted(),
            "Sorting the same ids in Kotlin gives a different order",
        )
    }

    @Test
    fun `range predicates on a uuid column compare by bytes`() {
        val client = clientWithConversations()

        assertEquals(DATABASE_ORDER.drop(2), client.publicIdsMatching(Conversation.publicId gt DATABASE_ORDER[1]))
        assertEquals(DATABASE_ORDER.drop(1), client.publicIdsMatching(Conversation.publicId gte DATABASE_ORDER[1]))
        assertEquals(DATABASE_ORDER.take(2), client.publicIdsMatching(Conversation.publicId lt DATABASE_ORDER[2]))
        assertEquals(DATABASE_ORDER.take(3), client.publicIdsMatching(Conversation.publicId lte DATABASE_ORDER[2]))
        assertEquals(
            DATABASE_ORDER.subList(1, 3),
            client.publicIdsMatching(
                Conversation.publicId gt DATABASE_ORDER[0],
                Conversation.publicId lt DATABASE_ORDER[3],
            ),
        )
    }

    @Test
    fun `an index range block on a uuid column uses the same order`() {
        val client = clientWithConversations()

        val leading = client.conversations.indexes
            .publicId { gte(DATABASE_ORDER[1]); lt(DATABASE_ORDER[3]) }
            .query { orderBy(Conversation.publicId.asc()) }
            .all(testViewerContext).getOrThrow().map { it.publicId }
        val afterTimestamp = client.conversations.indexes
            .updatedAt(TUESDAY)
            .publicId { gt(DATABASE_ORDER[1]) }
            .query { orderBy(Conversation.publicId.asc()) }
            .all(testViewerContext).getOrThrow().map { it.publicId }

        assertEquals(DATABASE_ORDER.subList(1, 3), leading)
        assertEquals(DATABASE_ORDER.drop(2), afterTimestamp)
    }

    @Test
    fun `a keyset page ordered by a timestamp and then a uuid continues after its cursor`() {
        val client = clientWithConversations()

        fun pageAfter(cursorUpdatedAt: Instant?, cursorPublicId: UUID?): List<UUID> =
            client.conversations.query {
                if (cursorUpdatedAt != null && cursorPublicId != null) {
                    where(
                        (Conversation.updatedAt lt cursorUpdatedAt) or
                            ((Conversation.updatedAt eq cursorUpdatedAt) and (Conversation.publicId lt cursorPublicId)),
                    )
                }
                orderBy(Conversation.updatedAt.desc())
                orderBy(Conversation.publicId.desc())
                limit(2)
            }.all(testViewerContext).getOrThrow().map { it.publicId }

        // Tuesday's three rows come first, highest id first, and Monday's row last.
        val firstPage = pageAfter(null, null)
        val secondPage = pageAfter(TUESDAY, firstPage.last())

        assertEquals(listOf(DATABASE_ORDER[3], DATABASE_ORDER[2]), firstPage)
        assertEquals(listOf(DATABASE_ORDER[1], DATABASE_ORDER[0]), secondPage)
    }

    @Test
    fun `MIN and MAX reject a uuid column`() {
        val driver = resetAndDriver()

        for (function in listOf(AggregateFunction.MIN, AggregateFunction.MAX)) {
            val failure = assertFailsWith<IllegalArgumentException> {
                driver.aggregate(Conversation.TABLE, function, "public_id", emptyList(), null)
            }
            assertEquals(
                "$function requires a comparable column, but conversations.public_id is UUID",
                failure.message,
            )
        }
    }
}
