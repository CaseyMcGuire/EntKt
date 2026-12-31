package entkt.runtime.mutation

import entkt.query.EntktInternal

/**
 * One create draft after its defaults are applied and its row is encoded, with the candidate that
 * rules check. Generated create code builds one per draft. It is public only because generated
 * code is compiled into the application's module.
 */
@EntktInternal
class PreparedCreate<out Candidate : WriteCandidate<*>>(
  val values: Map<String, Any?>,
  val candidate: Candidate,
)
