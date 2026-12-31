@file:MustUseReturnValues

package entkt.query

/**
 * A nullable group column. Extends [GroupableColumn] so a typed adapter can
 * preserve nullable group keys; NULLs fold into one `key == null` bucket.
 */
interface NullableGroupableColumn<E : Any, K> : GroupableColumn<E, K>
