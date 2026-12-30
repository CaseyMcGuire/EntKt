package entkt.migrations

/** What the predicate and default normalizers share: numeric literals, cast type names and outer parentheses. */
abstract class SqlExpressionNormalizer {
  companion object {
    /** A SQL numeric literal: `5`, `-5`, `1.5`, `.5`, `1e3`, `-1.5e-3`. */
    internal const val NUMERIC_LITERAL_PATTERN = "-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"

    private val NUMERIC_LITERAL = Regex(NUMERIC_LITERAL_PATTERN)

    private val WHITE_SPACE = Regex("\\s+")

    /** The length or precision of a type, as in `(3)` or `(10, 2)`. */
    private val TYPE_MODIFIER = Regex("\\s*\\(([0-9, ]*)\\)")

    /** A name that PostgreSQL reads the same with and without quotes. */
    private val UNQUOTED_SAFE_NAME = Regex("[a-z_][a-z0-9_]*")

    /** Type names a user may write, and the name PostgreSQL reports for each. */
    private val CAST_TYPE_ALIASES = mapOf(
      "int" to "integer",
      "int2" to "smallint",
      "int4" to "integer",
      "int8" to "bigint",
      "float4" to "real",
      "float8" to "double precision",
      "bool" to "boolean",
      "decimal" to "numeric",
      "timestamptz" to "timestamp with time zone",
      "timetz" to "time with time zone",
      "varchar" to "character varying",
      "char" to "character",
      "bpchar" to "character",
    )
  }

  protected fun isNumericLiteral(text: String): Boolean = NUMERIC_LITERAL.matches(text)

  protected fun collapseWhiteSpace(text: String): String = text.replace(WHITE_SPACE, " ")

  /**
   * The one spelling of a cast type: single spaces, aliases resolved to the name PostgreSQL
   * reports, and the modifier after the name, so `timestamptz(0)` and `timestamp(0) with time zone`
   * both become `timestamp with time zone(0)`.
   */
  protected fun canonicalCastTypeName(type: String): String {
    val singleSpaced = collapseWhiteSpace(type.trim())
    val modifierMatch = TYPE_MODIFIER.find(singleSpaced)
    if (modifierMatch == null) {
      return canonicalBaseTypeName(singleSpaced)
    }

    val modifier = modifierMatch.groupValues[1].replace(" ", "")
    val baseName = collapseWhiteSpace(singleSpaced.removeRange(modifierMatch.range).trim())

    return "${canonicalBaseTypeName(baseName)}($modifier)"
  }

  /** Removes parentheses that wrap the whole of [input], however many times it is wrapped. */
  protected fun removeBalancedOuterParentheses(input: String): String {
    var text = input
    while (text.startsWith("(") && text.endsWith(")") && firstParenthesisClosesAtTheEnd(text)) {
      text = text.substring(1, text.length - 1).trim()
    }

    return text
  }

  private fun canonicalBaseTypeName(name: String): String {
    val isQuoted = name.length >= 2 && name.startsWith("\"") && name.endsWith("\"")
    if (!isQuoted) {
      val lowercased = name.lowercase()
      return CAST_TYPE_ALIASES[lowercased] ?: lowercased
    }

    // A quoted name that needs its quotes, such as "Money", is its own type and keeps them. So does
    // "char", PostgreSQL's one-byte type, which is not the keyword `char`.
    val unquoted = name.removeSurrounding("\"")
    val meansTheSameUnquoted = unquoted.matches(UNQUOTED_SAFE_NAME) && unquoted != "char"
    if (!meansTheSameUnquoted) {
      return "\"$unquoted\""
    }

    return CAST_TYPE_ALIASES[unquoted] ?: unquoted
  }

  /** False for `(a = 1) OR (b = 2)`, whose first parenthesis closes in the middle. */
  private fun firstParenthesisClosesAtTheEnd(text: String): Boolean {
    var depth = 0
    for ((index, character) in text.withIndex()) {
      if (character == '(') {
        depth++
      }
      if (character == ')') {
        depth--
        if (depth == 0) {
          return index == text.length - 1
        }
      }
    }

    return false
  }
}
