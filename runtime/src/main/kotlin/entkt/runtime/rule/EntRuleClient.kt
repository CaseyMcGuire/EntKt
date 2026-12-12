package entkt.runtime.rule

import entkt.query.EntktInternal

/**
 * Marker for clients supplied to privacy and validation rules.
 *
 * Generated read-only clients implement this while retaining their schema-specific repository
 * APIs. The marker identifies the role; the generated surface provides the read-only API.
 */
@SubclassOptInRequired(EntktInternal::class)
interface EntRuleClient
