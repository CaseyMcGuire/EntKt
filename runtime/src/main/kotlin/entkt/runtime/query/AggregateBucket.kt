package entkt.runtime.query

import entkt.runtime.driver.DatabaseDriver

/**
 * A typed bucket for adapters built over [DatabaseDriver.aggregate]. [key] is
 * the group value and [value] the metric.
 */
data class AggregateBucket<K, V>(val key: K, val value: V)
