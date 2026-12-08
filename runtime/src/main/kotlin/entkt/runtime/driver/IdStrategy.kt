package entkt.runtime.driver

/**
 * How a [DatabaseDriver] should populate the id column when [DatabaseDriver.insert] is
 * called without one. UUIDs are minted by the generated `save()` (so
 * the caller can see the id without a round trip), but numeric auto-ids
 * are assigned by the driver itself — only the driver knows which ids
 * are already taken.
 */
enum class IdStrategy {
    /** DatabaseDriver assigns the next available `Int` per table. */
    AUTO_INT,
    /** DatabaseDriver assigns the next available `Long` per table. */
    AUTO_LONG,
    /** Caller (generated `save()`) provides a `UUID`. */
    CLIENT_UUID,
    /** Caller provides any id of any type — the driver just stores it. */
    EXPLICIT,
}
