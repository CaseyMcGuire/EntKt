package entkt.schema

/**
 * A schema's primary key: the column type and how values are assigned.
 *
 * It is also the [IndexableColumn] for the `id` column, so a schema can pass
 * its own `id` to `index(...)`:
 *
 * ```kotlin
 * val byChat = index("idx_messages_chat_id_id", chat.fk, id)
 * ```
 */
data class EntId(
    val type: FieldType,
    val autoIncrement: Boolean = false,
) : IndexableColumn {
    /** The primary key column is always named `id`. */
    override val fieldName: String
        get() = "id"

    companion object {
        fun int(): EntId = EntId(type = FieldType.INT, autoIncrement = true)
        fun long(): EntId = EntId(type = FieldType.LONG, autoIncrement = true)
        fun uuid(): EntId = EntId(type = FieldType.UUID)
        fun string(): EntId = EntId(type = FieldType.STRING)
    }
}