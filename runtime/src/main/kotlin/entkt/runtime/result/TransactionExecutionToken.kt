package entkt.runtime.result

import entkt.query.EntktInternal

/** Opaque capability carried only by the client bound to an open transaction. */
@EntktInternal
class TransactionExecutionToken internal constructor()
