package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.codegen.metadata.idStrategyName
import entkt.codegen.metadata.scalarFields
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.ManyToManyThrough
import entkt.schema.OnDelete

/**
 * `throughLink` helpers write junction rows straight through the driver, without the junction's
 * repo. Each numbered rule below rejects a junction that those writes would get wrong.
 */
internal object ThroughLinkJunctionRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        // The relationships declared from both sides, which Rule 6b applies to.
        val twoSidedKeys: Set<ManyToManyRelationshipKey> = run {
            val counts = mutableMapOf<ManyToManyRelationshipKey, Int>()
            for (schema in schemas) {
                for (edge in schema.edges()) {
                    val m2m = edge.kind as? EdgeKind.ManyToMany ?: continue
                    val through = m2m.through as? ManyToManyThrough.LinkTable ?: continue
                    val jn = through.junction.entityName
                    val k = ManyToManyRelationshipKey(jn, setOf(through.sourceEdge, through.targetEdge))
                    counts[k] = (counts[k] ?: 0) + 1
                }
            }
            counts.filterValues { it == 2 }.keys
        }

        for (schema in schemas) {
            for (edge in schema.edges()) {
                val m2m = edge.kind as? EdgeKind.ManyToMany ?: continue
                val through = m2m.through as? ManyToManyThrough.LinkTable ?: continue

                val junction = through.junction
                val junctionName = junction.entityName
                val ctx = "throughLink edge '${schema.entityName}.${edge.apiName}' " +
                    "(storage '${edge.name}', junction '$junctionName')"

                val junctionEdges = junction.edges()
                val sourceJunctionEdge = junctionEdges.firstOrNull { it.name == through.sourceEdge }
                if (sourceJunctionEdge == null) {
                    reasons.add("$ctx: sourceEdge '${through.sourceEdge}' not found on junction (codegen invariant)")
                    continue
                }
                val targetJunctionEdge = junctionEdges.firstOrNull { it.name == through.targetEdge }
                if (targetJunctionEdge == null) {
                    reasons.add("$ctx: targetEdge '${through.targetEdge}' not found on junction (codegen invariant)")
                    continue
                }
                val sourceBt = sourceJunctionEdge.kind as EdgeKind.BelongsTo
                val targetBt = targetJunctionEdge.kind as EdgeKind.BelongsTo

                // Rule 2: non-null junction FKs.
                if (!sourceBt.required) {
                    reasons.add(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') is nullable; " +
                            "throughLink requires both junction belongsTo edges to be non-null. " +
                            "Drop `.nullable()` on the junction, or model this relationship as throughEntity.",
                    )
                }
                if (!targetBt.required) {
                    reasons.add(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') is nullable; " +
                            "throughLink requires both junction belongsTo edges to be non-null. " +
                            "Drop `.nullable()` on the junction, or model this relationship as throughEntity.",
                    )
                }

                // Rule 4: OnDelete.CASCADE explicit.
                if (sourceBt.onDelete != OnDelete.CASCADE) {
                    reasons.add(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') has onDelete=" +
                            "${sourceBt.onDelete}; throughLink requires explicit OnDelete.CASCADE on " +
                            "both junction belongsTo edges. Add `.onDelete(OnDelete.CASCADE)` or " +
                            "model this relationship as throughEntity.",
                    )
                }
                if (targetBt.onDelete != OnDelete.CASCADE) {
                    reasons.add(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') has onDelete=" +
                            "${targetBt.onDelete}; throughLink requires explicit OnDelete.CASCADE on " +
                            "both junction belongsTo edges. Add `.onDelete(OnDelete.CASCADE)` or " +
                            "model this relationship as throughEntity.",
                    )
                }

                // Rule 4a: no `.uniqueIndex()` on a junction edge.
                if (sourceBt.unique) {
                    reasons.add(
                        "$ctx: source junction edge '${sourceJunctionEdge.apiName}' (storage '${sourceJunctionEdge.name}') declares `.uniqueIndex()`; this " +
                            "constrains each ${sourceJunctionEdge.target.entityName} " +
                            "to at most one junction row, turning the relationship into 1:1 and breaking " +
                            "M2M helper semantics. Drop `.uniqueIndex()` (the composite unique pair " +
                            "index from Rule 6 already enforces pair uniqueness) or model this " +
                            "relationship as throughEntity / hasOne+belongsTo.",
                    )
                }
                if (targetBt.unique) {
                    reasons.add(
                        "$ctx: target junction edge '${targetJunctionEdge.apiName}' (storage '${targetJunctionEdge.name}') declares `.uniqueIndex()`; this " +
                            "constrains each ${targetJunctionEdge.target.entityName} " +
                            "to at most one junction row, turning the relationship into 1:1 and breaking " +
                            "M2M helper semantics. Drop `.uniqueIndex()` (the composite unique pair " +
                            "index from Rule 6 already enforces pair uniqueness) or model this " +
                            "relationship as throughEntity / hasOne+belongsTo.",
                    )
                }

                val sourceFkCol = sourceBt.column
                val targetFkCol = targetBt.column

                // Rule 1a: no belongsTo edge besides the two named ones. Rule 1b cannot catch one,
                // because scalarFields() leaves out every belongsTo column.
                val extraBelongsTo = junctionEdges
                    .filter { it.kind is EdgeKind.BelongsTo }
                    .filter { it !== sourceJunctionEdge && it !== targetJunctionEdge }
                if (extraBelongsTo.isNotEmpty()) {
                    val names = extraBelongsTo.joinToString(", ") {
                        val bt = it.kind as EdgeKind.BelongsTo
                        val col = bt.column
                        "'${it.apiName}' (storage '${it.name}', FK column '$col' → ${it.target.entityName})"
                    }
                    reasons.add(
                        "$ctx: junction declares extra belongsTo edge(s) beyond the named " +
                            "sourceEdge/targetEdge: $names. throughLink helpers only populate the two " +
                            "FK columns named in the manyToMany declaration, so any additional " +
                            "junction FK would be left unset on insert. Drop the extra edge(s) or " +
                            "model this relationship as throughEntity.",
                    )
                }

                // Rule 1b: no payload fields.
                val payload = scalarFields(junction)
                if (payload.isNotEmpty()) {
                    val names = payload.joinToString(", ") { "'${it.apiName}' (column '${it.name}')" }
                    reasons.add(
                        "$ctx: junction carries payload field(s) $names besides the id and the two " +
                            "FK columns; throughLink helpers bypass the junction repo, so payload " +
                            "fields would silently skip defaults/hooks/validation. Move these fields " +
                            "to a domain-entity junction declared with throughEntity, or drop them.",
                    )
                }

                // Rule 3: no write-time modifiers on FK edges or their backing fields.
                val fieldsByName = junction.fields().associateBy { it.name }
                for ((label, junctionEdge) in listOf("source" to sourceJunctionEdge, "target" to targetJunctionEdge)) {
                    val belongsTo = junctionEdge.kind as EdgeKind.BelongsTo
                    if (belongsTo.immutable) {
                        reasons.add(
                            "$ctx: $label FK edge '${junctionEdge.apiName}' (storage '${junctionEdge.name}') is `.immutable()`; " +
                                "throughLink helpers never update junction rows, so the marker adds " +
                                "no enforcement on this path. Drop it or use throughEntity.",
                        )
                    }
                    val fkCol = belongsTo.column
                    val backing = fieldsByName[fkCol] ?: continue // synthesized FK has no backing Field, nothing to check
                    if (backing.sensitive) {
                        reasons.add(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') is `.sensitive()`; " +
                                "throughLink helpers bypass junction toString redaction, so the " +
                                "modifier would silently not apply. Drop it or use throughEntity.",
                        )
                    }
                    if (backing.default != null) {
                        reasons.add(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') has a `.default(...)`; " +
                                "throughLink helpers insert junction rows directly through the driver " +
                                "and never apply field defaults. Drop the default or use throughEntity.",
                        )
                    }
                    if (backing.updateDefault != null) {
                        reasons.add(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') has an " +
                                "`.updateDefault(...)`; throughLink helpers do not update junction " +
                                "rows after insert, so the marker is inert. Drop it or use throughEntity.",
                        )
                    }
                    if (backing.immutable) {
                        reasons.add(
                            "$ctx: $label FK backing field '${backing.apiName}' (column '${backing.name}') is `.immutable()`; " +
                                "throughLink helpers never update junction rows, so the marker adds " +
                                "no enforcement on this path. Drop it or use throughEntity.",
                        )
                    }
                    // No check for a unique backing field: ColumnMetadataRule requires its edge to be
                    // unique too, and Rule 4a has already rejected that.
                }

                // Rule 5: id strategy not EXPLICIT.
                if (idStrategyName(junction) == "EXPLICIT") {
                    reasons.add(
                        "$ctx: junction id strategy is EXPLICIT (caller-provided id); throughLink " +
                            "helpers cannot mint caller ids. Use an auto-numeric id (EntId.long() / " +
                            "EntId.int()) or a client-UUID id (EntId.uuid()), or model this " +
                            "relationship as throughEntity.",
                    )
                }

                // Rule 6: a non-partial unique index on the two FK columns, in either order.
                val indexes = try {
                    junction.indexes()
                } catch (e: Exception) {
                    // The remaining rules are all about the junction's indexes.
                    reasons.add("$ctx: junction indexes could not be resolved: ${e.message}")
                    continue
                }
                val qualifying = indexes.firstOrNull {
                    it.unique &&
                        it.where == null &&
                        it.fields.size == 2 &&
                        it.fields.toSet() == setOf(sourceFkCol, targetFkCol)
                }
                if (qualifying == null) {
                    reasons.add(
                        "$ctx: junction is missing a non-partial unique composite index on the " +
                            "pair ($sourceFkCol, $targetFkCol) (either column order). Declare one with " +
                            "`index(\"<name>\", <source_fk>, <target_fk>).unique()` (no `.where(...)`), " +
                            "or model this relationship as throughEntity.",
                    )
                }

                // Rule 6b: each side of a two-sided relationship reads by its own source FK, so it
                // needs an index that leads with it; the unique pair index covers only one side.
                // A lone declaration is exempt, so its source reads can be sequential scans when
                // its pair index leads with the target FK.
                val relationshipKey = ManyToManyRelationshipKey(junctionName, setOf(through.sourceEdge, through.targetEdge))
                val isTwoSided = relationshipKey in twoSidedKeys
                if (isTwoSided) {
                    val hasLeading = indexes.any { it.where == null && it.fields.firstOrNull() == sourceFkCol }
                    if (!hasLeading) {
                        reasons.add(
                            "$ctx is one side of a two-sided link table, so it reads by its source FK " +
                                "'$sourceFkCol', but the junction has no non-partial index leading with " +
                                "'$sourceFkCol'. Declare one leading with the source FK, e.g. " +
                                "`index(\"<name>\", <$sourceFkCol field>, <$targetFkCol field>)` " +
                                "(unique or not). The unique pair index only covers the side it leads with.",
                        )
                    }
                }

                // Rule 6a: no unique index on one FK column alone.
                val badFkUniqueIndex = indexes.firstOrNull { idx ->
                    idx.unique && idx.fields.size == 1 &&
                        (idx.fields.single() == sourceFkCol || idx.fields.single() == targetFkCol)
                }
                if (badFkUniqueIndex != null) {
                    reasons.add(
                        "$ctx: junction declares unique single-column index '${badFkUniqueIndex.name}' " +
                            "on '${badFkUniqueIndex.fields.single()}'; this constrains each endpoint " +
                            "to at most one junction row, turning the M2M into 1:1 and breaking helper " +
                            "semantics. Drop the `.unique()` (a non-unique single-column index for " +
                            "join planning is fine) or model this relationship as throughEntity.",
                    )
                }
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
