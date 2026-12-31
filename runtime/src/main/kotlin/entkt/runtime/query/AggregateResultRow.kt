package entkt.runtime.query

import entkt.runtime.driver.DatabaseDriver

/**
 * One row of [DatabaseDriver.aggregate]. [key] is the group's value, or null when the query is not
 * grouped or the group is the one of null keys. [value] is the result as a Kotlin value: `Long` for
 * a count or an integral sum, `Double` for an average or a floating sum, the column's type for a
 * minimum or maximum. An enum key is its stored name.
 */
data class AggregateResultRow(val key: Any?, val value: Any?)
