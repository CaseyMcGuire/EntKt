package entkt.migrations

/**
 * Rewrites an index predicate so that the text a schema declares and the text PostgreSQL reports for
 * the same predicate compare equal. It removes what the database adds when it stores a predicate:
 * outer parentheses, casts on literals, promotion casts on columns, and extra white space. It keeps a
 * cast that changes which rows match, written as `column::type` with type aliases resolved. Text
 * inside quotes is never changed.
 *
 * [columnTypes] maps a lowercased column name to its declared SQL type. A `::text` or `::numeric` cast
 * on a column is removed only when that type shows the cast loses nothing; with an empty map it is
 * always removed.
 *
 * A predicate it cannot reconcile, such as a cast on a function result, shows up as a difference.
 * Declare such a predicate the way the database reports it.
 */
fun normalizeWhere(predicate: String?, columnTypes: Map<String, String> = emptyMap()): String? {
  if (predicate == null) return null

  // Mask string literals before any rewrite: literal content is
  // semantic. `pg_get_expr` round-trips it verbatim, so two
  // predicates that differ only inside quotes select genuinely
  // different row sets — running the cast and whitespace rewrites
  // over literal bytes made `'foo::text'` compare equal to `'foo'`
  // and `'in  progress'` equal to `'in progress'`, which let
  // migration validation accept a
  // partial index whose predicate covers the wrong rows. Same rule
  // [normalizeDefault] applies to DEFAULT expressions. Doubled ''
  // escapes are part of one literal, and masking also keeps quoted
  // parens out of the outer-paren scan below.
  val literals = mutableListOf<String>()
  var s = WHERE_STRING_LITERAL.replace(predicate.trim()) { m ->
    literals.add(m.value)
    "\u0001${literals.size - 1}\u0002"
  }

  // Run the cast rewrites to a fixed point: each pass is a single
  // left-to-right scan, and stripping an inner cast can expose an
  // enclosing `(x)::type` the same scan already passed. The bound is
  // a defensive backstop — every rewrite either shortens the string
  // or moves a cast spelling to its canonical form, so real inputs
  // converge in a handful of iterations.
  var iterations = 0
  while (iterations++ < 100) {
    val before = s
    s = rewriteWhereCasts(s, literals, columnTypes)
    if (s == before) break
  }

  s = stripBalancedOuterParens(s)

  // Collapse runs of whitespace — masked literal content can't be touched.
  s = s.replace(Regex("\\s+"), " ")

  // Restore the literals verbatim.
  return WHERE_LITERAL_MASK.replace(s) { m -> literals[m.groupValues[1].toInt()] }
}

/** One fixed-point iteration of [normalizeWhere]'s cast rewrites. */
private fun rewriteWhereCasts(
  input: String,
  literals: List<String>,
  columnTypes: Map<String, String>,
): String {
  var s = input

  // Casts on masked string literals — deparser decoration recording
  // the type a constant was parsed as ('a'::text, '2020-01-01'::date).
  // Only modifier-less targets: 'foobar'::varchar(3) truncates and
  // stays part of the predicate's identity. A quoted numeric under a
  // numeric-family cast is the deparser's spelling of a plain number
  // ('-5'::integer, '5000000000'::bigint): resolve it to the bare
  // number so it reconciles with the DSL's `-5`.
  s = MASKED_LITERAL_CAST.replace(s) { m ->
    val index = m.groupValues[1].toInt()
    val target = canonicalCastType(m.groupValues[2])
    val content = literals[index].removeSurrounding("'")
    if (target in NUMERIC_CAST_TYPES && NUMERIC_LITERAL.matches(content)) content
    else "\u0001$index\u0002"
  }

  // Casts on parenthesized numeric literals ((1)::double precision,
  // (5)::numeric — modifier-less only, (1.55)::numeric(2,1) rounds),
  // then redundant parens around a bare number ((-5)). Both guarded
  // so a function call's trailing argument — `abs (5)::integer` —
  // is left alone.
  run {
    val current = s
    s = PAREN_NUMERIC_CAST.replace(current) { m ->
      if (isFunctionCallContext(current, m.range.first)) m.value else m.groupValues[1]
    }
  }
  run {
    val current = s
    s = PAREN_NUMERIC.replace(current) { m ->
      if (isFunctionCallContext(current, m.range.first)) m.value else m.groupValues[1]
    }
  }

  // Casts on bare or parenthesized column references: strip provable
  // promotions, keep and canonicalize everything else. The guard
  // keeps `upper (v)::text` — a cast on a function result — intact.
  run {
    val current = s
    s = WHERE_IDENT_CAST.replace(current) { m ->
      val parenIdent = m.groupValues[1]
      if (parenIdent.isNotEmpty() && isFunctionCallContext(current, m.range.first)) {
        m.value
      } else {
        val ident = parenIdent.ifEmpty { m.groupValues[2] }
        val type = m.groupValues[3]
        if (isStrippableColumnCast(ident, type, columnTypes)) ident
        else "$ident::${canonicalCastType(type)}"
      }
    }
  }

  // Unwrap parens around a kept cast chain so both spellings of the
  // same chain converge: ((c)::text)::integer canonicalizes through
  // (c::text)::integer to c::text::integer, matching the user's
  // c::text::integer.
  run {
    val current = s
    s = CHAIN_PAREN_UNWRAP.replace(current) { m ->
      if (isFunctionCallContext(current, m.range.first)) m.value else m.groupValues[1]
    }
  }

  return s
}

/** A single-quoted string literal, quotes doubled for escapes. */
private val WHERE_STRING_LITERAL = Regex("'(?:[^']|'')*'")

/** Placeholder emitted by [normalizeWhere]'s literal masking. */
private val WHERE_LITERAL_MASK = Regex("\u0001(\\d+)\u0002")

/** A SQL numeric literal: `5`, `-5`, `1.5`, `.5`, `1e3`, `-1.5e-3`. */
private const val NUMERIC_LITERAL_SRC =
  "-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"

/**
 * A cast target type in predicate position: one of PostgreSQL's
 * multi-word type names (case-insensitive — users write `::DOUBLE
 * PRECISION`, `pg_get_expr` deparses lowercase; a typmod may sit
 * after the first word, as in `timestamp(0) with time zone`), or a
 * single (optionally quoted) identifier, with an optional trailing
 * length/precision modifier. The multi-word names are enumerated so
 * the match can't swallow following SQL (`::integer AND b` must stop
 * at `integer`).
 */
private const val WHERE_CAST_TYPE =
  "(?i:double\\s+precision" +
    "|timestamp(?:\\s*\\([0-9, ]*\\))?\\s+with(?:out)?\\s+time\\s+zone" +
    "|time(?:\\s*\\([0-9, ]*\\))?\\s+with(?:out)?\\s+time\\s+zone" +
    "|character\\s+varying|bit\\s+varying" +
    "|\"?[a-zA-Z_][a-zA-Z0-9_]*\"?)(?:\\s*\\([0-9, ]*\\))?"

/**
 * [WHERE_CAST_TYPE] restricted to modifier-less spellings. The
 * lookahead rejects a following `(` entirely rather than matching the
 * bare base name — half-consuming `::varchar(3)` would orphan the
 * `(3)`.
 */
private const val WHERE_CAST_TYPE_NOMOD =
  "(?i:double\\s+precision|timestamp\\s+with(?:out)?\\s+time\\s+zone" +
    "|time\\s+with(?:out)?\\s+time\\s+zone|character\\s+varying|bit\\s+varying" +
    "|\"?[a-zA-Z_][a-zA-Z0-9_]*\"?)(?!\\s*\\()"

/** A modifier-less cast on a masked string literal. */
private val MASKED_LITERAL_CAST = Regex("\u0001(\\d+)\u0002::($WHERE_CAST_TYPE_NOMOD)")

/** A modifier-less cast on a parenthesized numeric literal. */
private val PAREN_NUMERIC_CAST = Regex("\\(\\s*($NUMERIC_LITERAL_SRC)\\s*\\)::($WHERE_CAST_TYPE_NOMOD)")

/** Redundant parens around a bare numeric literal. */
private val PAREN_NUMERIC = Regex("\\(\\s*($NUMERIC_LITERAL_SRC)\\s*\\)")

/** A cast on a parenthesized or bare column reference: `(col)::type` / `col::type`. */
private val WHERE_IDENT_CAST = Regex(
  "(?:\\(\\s*([a-zA-Z_][a-zA-Z0-9_]*)\\s*\\)|([a-zA-Z_][a-zA-Z0-9_]*))::($WHERE_CAST_TYPE)",
)

/** Parens wrapping a kept cast chain that is itself being cast again. */
private val CHAIN_PAREN_UNWRAP = Regex(
  "\\(\\s*([a-zA-Z_][a-zA-Z0-9_]*(?:::$WHERE_CAST_TYPE)+)\\s*\\)(?=::)",
)

/**
 * Whether the parenthesized group opening at [openParen] is a function
 * call's argument list rather than a grouped column reference: the
 * preceding word (whitespace allowed between a function name and its
 * parens) is an identifier that isn't a SQL keyword. Getting this
 * wrong corrupts the expression — `upper (v)::text` must not have
 * `(v)::text` rewritten out from under the call.
 */
private fun isFunctionCallContext(input: String, openParen: Int): Boolean {
  var i = openParen - 1
  while (i >= 0 && input[i].isWhitespace()) i--
  if (i < 0) return false
  if (!(input[i].isLetterOrDigit() || input[i] == '_')) return false
  val end = i + 1
  while (i >= 0 && (input[i].isLetterOrDigit() || input[i] == '_')) i--
  return input.substring(i + 1, end).lowercase() !in PREDICATE_KEYWORDS
}

/** SQL keywords that can directly precede a parenthesized expression. */
private val PREDICATE_KEYWORDS = setOf(
  "and", "or", "not", "in", "is", "like", "ilike", "similar", "to",
  "between", "symmetric", "escape", "when", "then", "else", "end",
  "case", "all", "any", "some", "exists", "distinct", "from", "by",
  "on", "where", "as", "null", "true", "false", "isnull", "notnull",
  "over", "collate",
)

/**
 * Whether stripping `ident::type` is a provably value-preserving
 * promotion. Only two targets qualify, and each needs the source
 * column's declared type to vouch for it:
 *
 * - `::text` from a case-preserving textual column. citext sources are
 *   excluded (its equality is case-insensitive, so `c::text` changes
 *   which rows match), and so are all other textual targets:
 *   `::character` means `character(1)` and truncates, `::name`
 *   truncates at 63 bytes, `::citext` flips comparisons the other way,
 *   and any length modifier truncates.
 * - `::numeric` from an integer-family column — the promotion
 *   `pg_get_expr` adds when an integer column meets a decimal literal.
 *   Float sources are excluded: binary → decimal conversion can round.
 *
 * A column the map doesn't know gets no benefit of the doubt. An empty
 * map (unit callers) keeps the unconditional legacy strip for these
 * two targets.
 */
private fun isStrippableColumnCast(
  ident: String,
  target: String,
  columnTypes: Map<String, String>,
): Boolean {
  val source = columnTypes[ident.lowercase()]
    ?.let { canonicalCastType(it).substringBefore("(").trim() }
  return when (canonicalCastType(target)) {
    "text" -> source?.let { it in CASE_PRESERVING_TEXTUAL_TYPES } ?: columnTypes.isEmpty()
    "numeric" -> source?.let { it in INTEGER_FAMILY_TYPES } ?: columnTypes.isEmpty()
    else -> false
  }
}

/**
 * Source types whose `::text` casts preserve both bytes and comparison
 * semantics. `citext` is deliberately absent (case-insensitive
 * equality), as is `character` (trailing-blank padding compares
 * differently through text).
 */
private val CASE_PRESERVING_TEXTUAL_TYPES = setOf("text", "character varying", "name")

/** Integer-family source types whose `::numeric` promotion is exact. */
private val INTEGER_FAMILY_TYPES =
  setOf("smallint", "integer", "bigint", "smallserial", "serial", "bigserial")

/** Cast targets under which a quoted numeric constant is a plain number. */
private val NUMERIC_CAST_TYPES =
  setOf("smallint", "integer", "bigint", "numeric", "real", "double precision", "oid")

/**
 * Canonical spelling for a cast type: whitespace collapsed, unquoted
 * names lowercased, and common aliases resolved to the name
 * `pg_get_expr` deparses, so `f::int8` and the reported `(f)::bigint`
 * compare equal. A length/precision modifier is preserved (spaces
 * dropped) and re-anchored after the canonical base name, wherever it
 * appeared — `timestamp(0) with time zone` and `timestamptz(0)` both
 * canonicalize to `timestamp with time zone(0)`.
 *
 * Quoted identifiers are case-sensitive in PostgreSQL, so a quoted
 * name that NEEDS its quotes — mixed case, like `"Money"` — keeps
 * them and its exact case: `"Money"` and `money` can be distinct
 * types with different behavior. A quoted-lowercase name is identical
 * to its unquoted spelling and folds into it.
 */
private fun canonicalCastType(type: String): String {
  var t = type.trim().replace(Regex("\\s+"), " ")
  var modifier: String? = null
  Regex("\\s*\\(([0-9, ]*)\\)").find(t)?.let { m ->
    modifier = m.groupValues[1].replace(" ", "")
    t = t.removeRange(m.range).trim().replace(Regex("\\s+"), " ")
  }
  val canonical = if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
    val inner = t.removeSurrounding("\"")
    // Quoted-lowercase normally IS the unquoted type — except
    // `"char"`, PostgreSQL's 1-byte type, which is distinct from
    // the keyword `char` (= character/bpchar).
    if (inner.matches(UNQUOTED_SAFE_NAME) && inner != "char") CAST_TYPE_ALIASES[inner] ?: inner
    else "\"$inner\""
  } else {
    val lower = t.lowercase()
    CAST_TYPE_ALIASES[lower] ?: lower
  }
  return if (modifier == null) canonical else "$canonical($modifier)"
}

/** A name whose quoted and unquoted spellings PostgreSQL treats identically. */
private val UNQUOTED_SAFE_NAME = Regex("[a-z_][a-z0-9_]*")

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

/**
 * Strip balanced outer parentheses from [input], repeatedly, as long as the
 * leading `(` matches the trailing `)` (i.e. they actually wrap the whole
 * expression, not a compound like `(a = 1) OR (b = 2)`).
 */
private fun stripBalancedOuterParens(input: String): String {
  var s = input
  while (s.startsWith("(") && s.endsWith(")")) {
    var depth = 0
    var wraps = false
    for ((i, c) in s.withIndex()) {
      when (c) {
        '(' -> depth++
        ')' -> {
          depth--
          if (depth == 0) {
            wraps = i == s.length - 1
            break
          }
        }
      }
    }
    if (!wraps) break
    s = s.substring(1, s.length - 1).trim()
  }
  return s
}

/**
 * Rewrites a column `DEFAULT` expression so that the form [formatSqlDefault] writes and the form
 * PostgreSQL reports for the same default compare equal. On a constant it removes the cast, the
 * parentheses around a negative number, and the quotes around a number. A quoted string keeps its
 * quotes, which separate the text `'now()'` from a call to `now()`. A cast on an expression is kept,
 * written as `expr::type`, because it changes what the default produces.
 */
fun normalizeDefault(expr: String?): String? {
  if (expr == null) return null
  val s = expr.trim()

  // A single-quoted string literal, optionally followed by a cast
  // (e.g. 'active'::text, '5'::bigint, 'a::b'). Never run the cast
  // regex over a value's bytes; keep the quotes unless the content is
  // a numeric literal (see KDoc).
  QUOTED_DEFAULT_LITERAL.matchEntire(s)?.let {
    val inner = it.groupValues[1]
    return if (NUMERIC_LITERAL.matches(inner)) inner else "'$inner'"
  }

  // Bare (unquoted) forms: peel trailing casts and the balanced
  // parens Postgres wraps around them, innermost-out — (now())::date
  // yields base now() and cast [date], (-5) yields -5 and no cast.
  var t = stripBalancedOuterParens(s)
  val casts = mutableListOf<String>()
  while (true) {
    val m = TRAILING_DEFAULT_CAST.find(t) ?: break
    casts.add(canonicalCastType(m.groupValues[1]))
    t = stripBalancedOuterParens(t.removeRange(m.range).trim())
  }
  t = t.replace(Regex("\\s+"), " ")

  // A numeric constant's modifier-less casts are decoration —
  // `1.5::double precision` means 1.5, and `(5)::text` produces the
  // same '5' the DSL's quoted `'5'` does — while a typmod cast
  // ((1.55)::numeric(2,1) is 1.6) changes the value and stays. An
  // expression's casts are always semantic and are re-attached in
  // cast order, canonicalized.
  if (casts.isEmpty()) return t
  if (NUMERIC_LITERAL.matches(t) && casts.none { it.contains("(") }) return t
  val reattached = t + casts.reversed().joinToString("") { "::$it" }

  // A base that reduced to a quoted literal under one cast —
  // `('x'::text)` — is the QUOTED_DEFAULT_LITERAL shape spelled with
  // parens; route it through the same rule so normalization is a
  // fixed point and both spellings share one key.
  QUOTED_DEFAULT_LITERAL.matchEntire(reattached)?.let {
    val inner = it.groupValues[1]
    return if (NUMERIC_LITERAL.matches(inner)) inner else "'$inner'"
  }
  return reattached
}

/** [NUMERIC_LITERAL_SRC] compiled, for whole-string literal checks. */
private val NUMERIC_LITERAL = Regex(NUMERIC_LITERAL_SRC)

/** PostgreSQL type-cast suffix, including multi-word types and length modifiers. */
private val CAST_SUFFIX =
  Regex("::\\s*\"?[a-zA-Z_][a-zA-Z0-9_]*(\\s+[a-zA-Z_][a-zA-Z0-9_]*)*\"?(\\s*\\([0-9, ]*\\))?")

/** A [CAST_SUFFIX]-shaped cast at the very end of a default expression, type captured. */
private val TRAILING_DEFAULT_CAST =
  Regex("::\\s*(\"?[a-zA-Z_][a-zA-Z0-9_]*(?:\\s+[a-zA-Z_][a-zA-Z0-9_]*)*\"?(?:\\s*\\([0-9, ]*\\))?)\\s*$")

/** A whole-string single-quoted literal (quotes doubled for escapes), optionally cast. */
private val QUOTED_DEFAULT_LITERAL =
  Regex("^'((?:[^']|'')*)'(?:$CAST_SUFFIX)?$")
