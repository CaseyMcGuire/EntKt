package entkt.codegen

/**
 * Shortens an index or constraint name to PostgreSQL's 63-byte limit. A name that is too long keeps
 * its start and ends in a hash of the whole name, so two long names stay different. The PostgreSQL
 * dialect calls this too, so the names entkt reports are the names migrations create.
 */
fun normalizeIdentifier(name: String): String {
  val bytes = name.toByteArray(Charsets.UTF_8)
  if (bytes.size <= 63) return name
  // 9 = underscore + 8 hex chars
  var prefixLen = 63 - 9
  while (prefixLen > 0 && (bytes[prefixLen].toInt() and 0xC0) == 0x80) prefixLen--
  val prefix = String(bytes, 0, prefixLen, Charsets.UTF_8)
  val hash = name.hashCode().toUInt().toString(16).padStart(8, '0')
  return "${prefix}_$hash"
}
