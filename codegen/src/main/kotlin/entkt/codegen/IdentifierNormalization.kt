package entkt.codegen

/**
 * Normalize an identifier to Postgres's 63-byte NAMEDATALEN limit.
 * Mirrors the truncation+hash logic in [PostgresTypeMapper] so that
 * explain text/json output matches the actual database names.
 */
internal fun normalizeIdentifier(name: String): String {
    val bytes = name.toByteArray(Charsets.UTF_8)
    if (bytes.size <= 63) return name
    // 9 = underscore + 8 hex chars
    var prefixLen = 63 - 9
    while (prefixLen > 0 && (bytes[prefixLen].toInt() and 0xC0) == 0x80) prefixLen--
    val prefix = String(bytes, 0, prefixLen, Charsets.UTF_8)
    val hash = name.hashCode().toUInt().toString(16).padStart(8, '0')
    return "${prefix}_$hash"
}
