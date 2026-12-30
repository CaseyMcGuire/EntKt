package entkt.migrations

/**
 * Rewrites an index predicate so that the text a schema declares and the text PostgreSQL reports for
 * the same predicate compare equal.
 *
 * [columnTypes] maps a lowercased column name to its declared SQL type. A `::text` or `::numeric`
 * cast on a column is removed only when that type shows the cast loses nothing; with an empty map
 * it is always removed.
 */
class IndexPredicateNormalizer(
  private val columnTypes: Map<String, String> = emptyMap(),
) : SqlExpressionNormalizer() {
  companion object {
    /** Removing one cast can uncover another, so the rewrites repeat until nothing changes. */
    private const val MAX_CAST_REWRITE_PASSES = 100

    private const val IDENTIFIER_PATTERN = "[a-zA-Z_][a-zA-Z0-9_]*"

    /**
     * A cast's type: one of PostgreSQL's multi-word type names or a single name, with an optional
     * modifier. The multi-word names are listed so that `::integer AND b` stops at `integer`.
     */
    private const val CAST_TYPE_PATTERN =
      "(?i:double\\s+precision" +
        "|timestamp(?:\\s*\\([0-9, ]*\\))?\\s+with(?:out)?\\s+time\\s+zone" +
        "|time(?:\\s*\\([0-9, ]*\\))?\\s+with(?:out)?\\s+time\\s+zone" +
        "|character\\s+varying|bit\\s+varying" +
        "|\"?[a-zA-Z_][a-zA-Z0-9_]*\"?)(?:\\s*\\([0-9, ]*\\))?"

    /** [CAST_TYPE_PATTERN] without a modifier. It matches nothing of `::varchar(3)`, not the bare `varchar`. */
    private const val CAST_TYPE_WITHOUT_MODIFIER_PATTERN =
      "(?i:double\\s+precision|timestamp\\s+with(?:out)?\\s+time\\s+zone" +
        "|time\\s+with(?:out)?\\s+time\\s+zone|character\\s+varying|bit\\s+varying" +
        "|\"?[a-zA-Z_][a-zA-Z0-9_]*\"?)(?!\\s*\\()"

    /** A quoted string, with a doubled quote as an escape. */
    private val STRING_LITERAL = Regex("'(?:[^']|'')*'")

    /** The placeholder that stands for a quoted string while the text around it is rewritten. */
    private val MASKED_STRING_LITERAL = Regex("\u0001(\\d+)\u0002")

    private val CAST_ON_MASKED_STRING_LITERAL =
      Regex("\u0001(\\d+)\u0002::($CAST_TYPE_WITHOUT_MODIFIER_PATTERN)")

    private val CAST_ON_PARENTHESIZED_NUMBER =
      Regex("\\(\\s*($NUMERIC_LITERAL_PATTERN)\\s*\\)::($CAST_TYPE_WITHOUT_MODIFIER_PATTERN)")

    private val PARENTHESIZED_NUMBER = Regex("\\(\\s*($NUMERIC_LITERAL_PATTERN)\\s*\\)")

    /** `(column)::type` or `column::type`. */
    private val CAST_ON_COLUMN =
      Regex("(?:\\(\\s*($IDENTIFIER_PATTERN)\\s*\\)|($IDENTIFIER_PATTERN))::($CAST_TYPE_PATTERN)")

    /** Parentheses around `column::type` that is cast again, as in `(column::text)::integer`. */
    private val PARENTHESIZED_CAST_CHAIN =
      Regex("\\(\\s*($IDENTIFIER_PATTERN(?:::$CAST_TYPE_PATTERN)+)\\s*\\)(?=::)")

    /** Keywords that can stand directly before a parenthesis without being a function name. */
    private val KEYWORDS_BEFORE_PARENTHESES = setOf(
      "and", "or", "not", "in", "is", "like", "ilike", "similar", "to",
      "between", "symmetric", "escape", "when", "then", "else", "end",
      "case", "all", "any", "some", "exists", "distinct", "from", "by",
      "on", "where", "as", "null", "true", "false", "isnull", "notnull",
      "over", "collate",
    )

    /** Column types whose `::text` cast changes no value and no comparison. `citext` is not one. */
    private val CASE_PRESERVING_TEXT_TYPES = setOf("text", "character varying", "name")

    /** Column types whose `::numeric` cast is exact. */
    private val INTEGER_TYPES = setOf("smallint", "integer", "bigint", "smallserial", "serial", "bigserial")

    /** Cast types under which a quoted number is a plain number, as in `'-5'::integer`. */
    private val NUMERIC_CAST_TYPES =
      setOf("smallint", "integer", "bigint", "numeric", "real", "double precision", "oid")
  }

  /** A predicate with each quoted string replaced by a placeholder, and the strings it had. */
  private class MaskedPredicate(val text: String, val stringLiterals: List<String>)

  /**
   * Removes what the database adds when it stores a predicate: outer parentheses, casts on
   * literals, casts on columns that lose nothing, and extra white space. A cast that changes which
   * rows match is kept, written as `column::type`. Text inside quotes is never changed.
   *
   * A predicate this cannot reconcile, such as a cast on a function result, compares as different.
   */
  fun normalize(predicate: String?): String? {
    if (predicate == null) {
      return null
    }

    val masked = maskStringLiterals(predicate.trim())
    val withoutAddedCasts = rewriteCastsUntilStable(masked)
    val withoutOuterParentheses = removeBalancedOuterParentheses(withoutAddedCasts)
    val singleSpaced = collapseWhiteSpace(withoutOuterParentheses)

    return restoreStringLiterals(singleSpaced, masked.stringLiterals)
  }

  /** Quoted text decides which rows match, so no rewrite may touch it. */
  private fun maskStringLiterals(predicate: String): MaskedPredicate {
    val stringLiterals = mutableListOf<String>()
    val text = STRING_LITERAL.replace(predicate) { match ->
      stringLiterals.add(match.value)
      maskFor(stringLiterals.size - 1)
    }

    return MaskedPredicate(text, stringLiterals)
  }

  private fun maskFor(literalIndex: Int): String = "\u0001$literalIndex\u0002"

  private fun restoreStringLiterals(text: String, stringLiterals: List<String>): String =
    MASKED_STRING_LITERAL.replace(text) { match -> stringLiterals[match.groupValues[1].toInt()] }

  private fun rewriteCastsUntilStable(masked: MaskedPredicate): String {
    var text = masked.text
    for (pass in 1..MAX_CAST_REWRITE_PASSES) {
      val rewritten = rewriteCastsOnce(text, masked.stringLiterals)
      if (rewritten == text) {
        return text
      }
      text = rewritten
    }

    return text
  }

  private fun rewriteCastsOnce(text: String, stringLiterals: List<String>): String {
    val withoutStringLiteralCasts = removeCastsOnStringLiterals(text, stringLiterals)
    val withoutNumberCasts = removeCastsOnParenthesizedNumbers(withoutStringLiteralCasts)
    val withoutNumberParentheses = removeParenthesesAroundNumbers(withoutNumberCasts)
    val withColumnCastsRewritten = rewriteCastsOnColumns(withoutNumberParentheses)

    return removeParenthesesAroundCastChains(withColumnCastsRewritten)
  }

  /**
   * `'a'::text` becomes `'a'`, and a quoted number under a numeric cast, as in `'-5'::integer`,
   * becomes the bare number. A cast with a modifier stays: `'foobar'::varchar(3)` truncates.
   */
  private fun removeCastsOnStringLiterals(text: String, stringLiterals: List<String>): String =
    CAST_ON_MASKED_STRING_LITERAL.replace(text) { match ->
      val literalIndex = match.groupValues[1].toInt()
      val castTypeName = canonicalCastTypeName(match.groupValues[2])
      val literalContent = stringLiterals[literalIndex].removeSurrounding("'")
      val isQuotedNumber = castTypeName in NUMERIC_CAST_TYPES && isNumericLiteral(literalContent)

      if (isQuotedNumber) {
        literalContent
      } else {
        maskFor(literalIndex)
      }
    }

  /** `(1)::double precision` becomes `1`. A cast with a modifier stays: `(1.55)::numeric(2,1)` rounds. */
  private fun removeCastsOnParenthesizedNumbers(text: String): String =
    CAST_ON_PARENTHESIZED_NUMBER.replace(text) { match -> capturedTextUnlessFunctionArgument(text, match) }

  /** `(-5)` becomes `-5`. */
  private fun removeParenthesesAroundNumbers(text: String): String =
    PARENTHESIZED_NUMBER.replace(text) { match -> capturedTextUnlessFunctionArgument(text, match) }

  /** What [match] captured, or the match unchanged when its parentheses are a function's argument list. */
  private fun capturedTextUnlessFunctionArgument(text: String, match: MatchResult): String {
    if (isFunctionArgumentList(text, match.range.first)) {
      return match.value
    }

    return match.groupValues[1]
  }

  /** A cast on a column that loses nothing is removed. Any other becomes `column::type`. */
  private fun rewriteCastsOnColumns(text: String): String =
    CAST_ON_COLUMN.replace(text) { match -> rewriteCastOnColumn(text, match) }

  private fun rewriteCastOnColumn(text: String, match: MatchResult): String {
    val parenthesizedColumnName = match.groupValues[1]

    // In `upper (v)::text` the cast is on the function's result, not on `v`.
    val isCastOnFunctionResult =
      parenthesizedColumnName.isNotEmpty() && isFunctionArgumentList(text, match.range.first)
    if (isCastOnFunctionResult) {
      return match.value
    }

    val columnName = parenthesizedColumnName.ifEmpty { match.groupValues[2] }
    val castType = match.groupValues[3]
    if (losesNothing(columnName, castType)) {
      return columnName
    }

    return "$columnName::${canonicalCastTypeName(castType)}"
  }

  /** `(column::text)::integer` becomes `column::text::integer`, the way a user writes it. */
  private fun removeParenthesesAroundCastChains(text: String): String =
    PARENTHESIZED_CAST_CHAIN.replace(text) { match -> capturedTextUnlessFunctionArgument(text, match) }

  /**
   * Whether the parenthesis at [openParenthesisIndex] opens a function's argument list: the word
   * before it is a name and not a keyword.
   */
  private fun isFunctionArgumentList(text: String, openParenthesisIndex: Int): Boolean {
    var index = openParenthesisIndex - 1
    while (index >= 0 && text[index].isWhitespace()) {
      index--
    }
    if (index < 0 || !isNameCharacter(text[index])) {
      return false
    }

    val wordEnd = index + 1
    while (index >= 0 && isNameCharacter(text[index])) {
      index--
    }
    val wordBefore = text.substring(index + 1, wordEnd).lowercase()

    return wordBefore !in KEYWORDS_BEFORE_PARENTHESES
  }

  private fun isNameCharacter(character: Char): Boolean = character.isLetterOrDigit() || character == '_'

  /**
   * Whether casting [columnName] to [castType] changes no value and no comparison: `::text` from a
   * case-preserving text column, or `::numeric` from an integer column. A column that
   * [columnTypes] does not list is not trusted, unless the map is empty.
   */
  private fun losesNothing(columnName: String, castType: String): Boolean {
    val declaredType = columnTypes[columnName.lowercase()]
    val safeSourceTypes = when (canonicalCastTypeName(castType)) {
      "text" -> CASE_PRESERVING_TEXT_TYPES
      "numeric" -> INTEGER_TYPES
      else -> return false
    }
    if (declaredType == null) {
      return columnTypes.isEmpty()
    }

    val declaredTypeName = canonicalCastTypeName(declaredType).substringBefore("(").trim()

    return declaredTypeName in safeSourceTypes
  }
}
