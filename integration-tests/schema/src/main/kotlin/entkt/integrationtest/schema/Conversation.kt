package entkt.integrationtest.schema

import entkt.schema.EntId
import entkt.schema.EntSchema

/** UUID-ordering fixture: a list sorted by a timestamp and then a UUID, as a chat list is. */
class Conversation : EntSchema("conversations", clientName = "conversations") {
    override val id = EntId.long()

    val publicId by uuid("public_id").uniqueIndex()
    val updatedAt by instant("updated_at")

    val byUpdatedAtAndPublicId = index("idx_conversations_updated_at_public_id", updatedAt, publicId)
}
