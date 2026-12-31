package entkt.runtime.mutation

/**
 * Which writes a client refuses to run outside a transaction. The check runs first, before any
 * hook, rule or database call, and fails with [TransactionRequiredException].
 *
 * - [Optional], the default: none.
 * - [RequiredForMultiWrite]: `createMany` with two or more rows and `deleteMany`, however many rows
 *   match. A write of one row stays allowed.
 * - [RequiredForAllWrites]: every create, update and delete.
 */
enum class TransactionRequirement {
  Optional,
  RequiredForMultiWrite,
  RequiredForAllWrites,
}
