package entkt.runtime.query

import entkt.runtime.driver.DatabaseDriver

/**
 * The aggregate function computed by [DatabaseDriver.aggregate]. V1 supports a single
 * metric per call.
 */
enum class AggregateFunction { COUNT, SUM, AVG, MIN, MAX }
