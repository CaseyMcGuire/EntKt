package entkt.migrations

/**
 * Rewrites a column `DEFAULT` expression so that the form [DatabaseDialect.formatDefault] writes and
 * the form PostgreSQL reports for the same default compare equal.
 */
class ColumnDefaultNormalizer : SqlExpressionNormalizer() {
  companion object {
    private const val CAST_TYPE_PATTERN =
      "\"?[a-zA-Z_][a-zA-Z0-9_]*(?:\\s+[a-zA-Z_][a-zA-Z0-9_]*)*\"?(?:\\s*\\([0-9, ]*\\))?"

    /** A cast at the very end of an expression, with its type captured. */
    private val TRAILING_CAST = Regex("::\\s*($CAST_TYPE_PATTERN)\\s*$")

    /** A whole expression that is one quoted string, with or without a cast. Its content is captured. */
    private val QUOTED_LITERAL = Regex("^'((?:[^']|'')*)'(?:::\\s*$CAST_TYPE_PATTERN)?$")
  }

  /** An expression with its trailing casts taken off. */
  private class ExpressionWithoutCasts(val base: String, val castTypeNamesOutermostFirst: List<String>)

  /**
   * On a constant it removes the cast, the parentheses around a negative number and the quotes
   * around a number. A quoted string keeps its quotes, which separate the text `'now()'` from a
   * call to `now()`. A cast on an expression changes what the default produces, so it is kept,
   * written as `expression::type`.
   */
  fun normalize(expression: String?): String? {
    if (expression == null) {
      return null
    }

    val trimmed = expression.trim()
    val quotedLiteral = normalizeQuotedLiteral(trimmed)
    if (quotedLiteral != null) {
      return quotedLiteral
    }

    val withoutCasts = removeTrailingCasts(trimmed)
    val base = collapseWhiteSpace(withoutCasts.base)
    val castTypeNames = withoutCasts.castTypeNamesOutermostFirst
    if (castTypeNames.isEmpty()) {
      return base
    }

    // `1.5::double precision` means 1.5. A cast with a modifier, as in `(1.55)::numeric(2,1)`,
    // changes the number and stays.
    val isNumberUnderPlainCasts = isNumericLiteral(base) && castTypeNames.none { it.contains("(") }
    if (isNumberUnderPlainCasts) {
      return base
    }

    val withCasts = base + castTypeNames.reversed().joinToString("") { "::$it" }

    // `('x'::text)` has become `'x'::text`, the quoted literal form.
    return normalizeQuotedLiteral(withCasts) ?: withCasts
  }

  /** The quoted string [text] without its cast, or the bare number when its content is one. Null for anything else. */
  private fun normalizeQuotedLiteral(text: String): String? {
    val match = QUOTED_LITERAL.matchEntire(text) ?: return null
    val content = match.groupValues[1]
    if (isNumericLiteral(content)) {
      return content
    }

    return "'$content'"
  }

  /** Takes off each trailing cast and the parentheses it applied to: `(now())::date` gives `now()` and `date`. */
  private fun removeTrailingCasts(expression: String): ExpressionWithoutCasts {
    var base = removeBalancedOuterParentheses(expression)
    val castTypeNames = mutableListOf<String>()
    while (true) {
      val castMatch = TRAILING_CAST.find(base) ?: break
      castTypeNames.add(canonicalCastTypeName(castMatch.groupValues[1]))
      base = removeBalancedOuterParentheses(base.removeRange(castMatch.range).trim())
    }

    return ExpressionWithoutCasts(base, castTypeNames)
  }
}
