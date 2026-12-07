package entkt.migrations

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The differ must hold introspected FKs to the same standard the
 * auto-DDL guard applies: a hand-written constraint with NOT VALID,
 * DEFERRABLE, MATCH FULL, or an ON UPDATE or ON DELETE action the
 * schema did not declare is not the FK entkt would create, and
 * comparing it equal would let `migrate validate` report no drift for
 * rules nobody declared. RESTRICT and NO ACTION are different actions.
 */
class FkSemanticsDiffTest {

    private val differ = SchemaDiffer()

    private fun postsTable(fk: NormalizedForeignKey) = NormalizedTable(
        name = "posts",
        columns = listOf(
            NormalizedColumn("id", "serial", nullable = false, primaryKey = true),
            NormalizedColumn("author_id", "integer", nullable = false, primaryKey = false),
        ),
        indexes = emptyList(),
        foreignKeys = listOf(fk),
    )

    private val desiredFk = NormalizedForeignKey(
        columns = listOf("author_id"),
        targetTable = "users",
        targetColumns = listOf("id"),
        onDelete = FkAction.NO_ACTION,
    )

    private fun introspectedFk(
        onDelete: FkAction = FkAction.NO_ACTION,
        onUpdate: FkAction = FkAction.NO_ACTION,
        matchType: FkMatchType = FkMatchType.SIMPLE,
        deferrable: Boolean = false,
        initiallyDeferred: Boolean = false,
        validated: Boolean = true,
        columns: List<String> = listOf("author_id"),
        targetColumns: List<String> = listOf("id"),
    ) = NormalizedForeignKey(
        columns = columns,
        targetTable = "users",
        targetColumns = targetColumns,
        constraintName = "fk_posts_author_id",
        onDelete = onDelete,
        onUpdate = onUpdate,
        matchType = matchType,
        deferrable = deferrable,
        initiallyDeferred = initiallyDeferred,
        validated = validated,
    )

    private fun diff(current: NormalizedForeignKey): DiffResult = differ.diff(
        NormalizedSchema(mapOf("posts" to postsTable(desiredFk))),
        NormalizedSchema(mapOf("posts" to postsTable(current))),
    )

    private fun assertDropAndReAdd(result: DiffResult) {
        assertEquals(1, result.manual.filterIsInstance<MigrationOp.DropForeignKey>().size, "manual drop expected")
        assertEquals(1, result.ops.filterIsInstance<MigrationOp.AddForeignKey>().size, "auto re-add expected")
    }

    private fun assertNoDrift(result: DiffResult) {
        assertTrue(result.ops.isEmpty(), "no auto ops expected; got ${result.ops}")
        assertTrue(result.manual.isEmpty(), "no manual ops expected; got ${result.manual}")
    }

    @Test
    fun `matching immediate constraint reports no drift`() {
        assertNoDrift(diff(introspectedFk(onDelete = FkAction.NO_ACTION)))
    }

    @Test
    fun `RESTRICT is drift against the NO ACTION entkt renders`() {
        assertDropAndReAdd(diff(introspectedFk(onDelete = FkAction.RESTRICT)))
    }

    @Test
    fun `NO ACTION is drift against a declared RESTRICT`() {
        val declaredRestrict = desiredFk.copy(onDelete = FkAction.RESTRICT)
        assertDropAndReAdd(differ.diff(
            NormalizedSchema(mapOf("posts" to postsTable(declaredRestrict))),
            NormalizedSchema(mapOf("posts" to postsTable(introspectedFk(onDelete = FkAction.NO_ACTION)))),
        ))
    }

    @Test
    fun `ON UPDATE RESTRICT is drift`() {
        assertDropAndReAdd(diff(introspectedFk(onUpdate = FkAction.RESTRICT)))
    }

    @Test
    fun `NOT VALID constraint is drift`() {
        assertDropAndReAdd(diff(introspectedFk(validated = false)))
    }

    @Test
    fun `ON UPDATE CASCADE is drift`() {
        assertDropAndReAdd(diff(introspectedFk(onUpdate = FkAction.CASCADE)))
    }

    @Test
    fun `a declared ON UPDATE action matches the same action in the database`() {
        val declaredCascade = desiredFk.copy(onUpdate = FkAction.CASCADE)
        assertNoDrift(differ.diff(
            NormalizedSchema(mapOf("posts" to postsTable(declaredCascade))),
            NormalizedSchema(mapOf("posts" to postsTable(introspectedFk(onUpdate = FkAction.CASCADE)))),
        ))
    }

    @Test
    fun `ON UPDATE NO ACTION is drift against a declared ON UPDATE action`() {
        val declaredCascade = desiredFk.copy(onUpdate = FkAction.CASCADE)
        val result = differ.diff(
            NormalizedSchema(mapOf("posts" to postsTable(declaredCascade))),
            NormalizedSchema(mapOf("posts" to postsTable(introspectedFk(onUpdate = FkAction.NO_ACTION)))),
        )

        assertDropAndReAdd(result)
        val added = result.ops.filterIsInstance<MigrationOp.AddForeignKey>().single()
        assertEquals(FkAction.CASCADE, added.fk.onUpdate)
    }

    @Test
    fun `a named key matches a live key with that name`() {
        val named = desiredFk.copy(constraintName = "fk_posts_author_id")
        assertNoDrift(differ.diff(
            NormalizedSchema(mapOf("posts" to postsTable(named))),
            NormalizedSchema(mapOf("posts" to postsTable(introspectedFk()))),
        ))
    }

    @Test
    fun `a named key is drift against the same key under another name`() {
        val named = desiredFk.copy(constraintName = "fk_post_author")
        val result = differ.diff(
            NormalizedSchema(mapOf("posts" to postsTable(named))),
            NormalizedSchema(mapOf("posts" to postsTable(introspectedFk()))),
        )

        assertDropAndReAdd(result)
        val dropped = result.manual.filterIsInstance<MigrationOp.DropForeignKey>().single()
        assertEquals("fk_posts_author_id", dropped.constraintName)
        val added = result.ops.filterIsInstance<MigrationOp.AddForeignKey>().single()
        assertEquals("fk_post_author", added.fk.constraintName)
    }

    @Test
    fun `a desired key with no name is satisfied under any name`() {
        assertNoDrift(diff(introspectedFk().copy(constraintName = "legacy_author_key")))
    }

    @Test
    fun `among identical twins the one carrying the name survives`() {
        val desired = desiredFk.copy(constraintName = "fk_post_author")
        val named = introspectedFk().copy(constraintName = "fk_post_author")
        val twin = introspectedFk().copy(constraintName = "aa_legacy_author_key")

        for (liveKeys in listOf(listOf(named, twin), listOf(twin, named))) {
            val result = differ.diff(
                NormalizedSchema(mapOf("posts" to postsTable(desired))),
                NormalizedSchema(mapOf("posts" to postsTable(named).copy(foreignKeys = liveKeys))),
            )
            assertTrue(result.ops.isEmpty(), "the named key should not be re-added; got ${result.ops}")
            val drops = result.manual.filterIsInstance<MigrationOp.DropForeignKey>()
            assertEquals(listOf<String?>("aa_legacy_author_key"), drops.map { it.constraintName })
        }
    }

    @Test
    fun `MATCH FULL is drift`() {
        assertDropAndReAdd(diff(introspectedFk(matchType = FkMatchType.FULL)))
    }

    @Test
    fun `DEFERRABLE constraint is drift`() {
        assertDropAndReAdd(diff(introspectedFk(deferrable = true)))
    }

    @Test
    fun `deferred NO ACTION cannot be replaced by RESTRICT`() {
        val desired = desiredFk.copy(onDelete = FkAction.NO_ACTION, deferrable = true, initiallyDeferred = true)
        for (current in listOf(
            desired.copy(onDelete = FkAction.RESTRICT),
            desired.copy(onUpdate = FkAction.RESTRICT),
            desired.copy(initiallyDeferred = false),
            desired.copy(deferrable = false, initiallyDeferred = false),
        )) {
            assertDropAndReAdd(differ.diff(
                NormalizedSchema(mapOf("posts" to postsTable(desired))),
                NormalizedSchema(mapOf("posts" to postsTable(current))),
            ))
        }
        assertNoDrift(differ.diff(
            NormalizedSchema(mapOf("posts" to postsTable(desired))),
            NormalizedSchema(mapOf("posts" to postsTable(desired.copy(constraintName = "custom_name")))),
        ))
    }

    @Test
    fun `making one required relationship optional drops only its constraint`() {
        val profile = NormalizedForeignKey(
            columns = listOf("id"), targetTable = "profiles", targetColumns = listOf("user_id"),
            onDelete = FkAction.NO_ACTION, constraintName = "required_one_users_profile",
            deferrable = true, initiallyDeferred = true,
        )
        val settings = profile.copy(targetTable = "settings", constraintName = "required_one_users_settings")
        val current = postsTable(profile).copy(name = "users", foreignKeys = listOf(profile, settings))
        val desired = current.copy(foreignKeys = listOf(settings))

        val result = differ.diff(
            NormalizedSchema(mapOf("users" to desired)),
            NormalizedSchema(mapOf("users" to current)),
        )
        assertTrue(result.ops.isEmpty())
        assertEquals(
            listOf(MigrationOp.DropForeignKey("users", listOf("id"), "required_one_users_profile")),
            result.manual,
        )
    }

    @Test
    fun `ON DELETE SET DEFAULT never collapses into an inferred action`() {
        // A nullable FK's DSL default resolves to SET NULL. Before
        // the exact-action model, SET DEFAULT introspected to null and
        // nullability inference made the two compare equal.
        val desired = desiredFk.copy(onDelete = FkAction.SET_NULL)
        val current = introspectedFk(onDelete = FkAction.SET_DEFAULT)
        val result = differ.diff(
            NormalizedSchema(mapOf("posts" to postsTable(desired))),
            NormalizedSchema(mapOf("posts" to postsTable(current))),
        )
        assertDropAndReAdd(result)
    }

    @Test
    fun `composite FK sharing the first column never matches a single-column FK`() {
        val composite = introspectedFk(
            columns = listOf("author_id", "org_id"),
            targetColumns = listOf("id", "org_id"),
        )
        val result = diff(composite)

        // Different identity: the desired single-column FK is added,
        // the composite is dropped — not silently "matched" on the
        // shared first column.
        assertEquals(1, result.ops.filterIsInstance<MigrationOp.AddForeignKey>().size)
        val drops = result.manual.filterIsInstance<MigrationOp.DropForeignKey>()
        assertEquals(1, drops.size)
        assertEquals(listOf("author_id", "org_id"), drops[0].columns)
    }

    private fun diffAgainstTwins(vararg current: NormalizedForeignKey): DiffResult = differ.diff(
        NormalizedSchema(mapOf("posts" to postsTable(desiredFk))),
        NormalizedSchema(
            mapOf("posts" to postsTable(current[0]).copy(foreignKeys = current.toList())),
        ),
    )

    @Test
    fun `an undeclared twin on the same endpoints is dropped not masked`() {
        // Postgres allows several live FKs on identical endpoints; all
        // are enforced. A matching constraint must not hide a CASCADE
        // twin nobody declared, whichever order introspection returns.
        val matching = introspectedFk(onDelete = FkAction.NO_ACTION)
        val cascadeTwin = introspectedFk(onDelete = FkAction.CASCADE)
            .copy(constraintName = "zz_extra_cascade")

        for (result in listOf(diffAgainstTwins(matching, cascadeTwin), diffAgainstTwins(cascadeTwin, matching))) {
            assertTrue(result.ops.isEmpty(), "matching constraint should not be re-added; got ${result.ops}")
            val drops = result.manual.filterIsInstance<MigrationOp.DropForeignKey>()
            assertEquals(1, drops.size, "exactly the twin should be dropped; got ${result.manual}")
            assertEquals("zz_extra_cascade", drops[0].constraintName)
        }
    }

    @Test
    fun `twin constraints with no match are all dropped before the re-add`() {
        val cascade = introspectedFk(onDelete = FkAction.CASCADE)
        val notValid = introspectedFk(validated = false).copy(constraintName = "zz_not_valid")
        val result = diffAgainstTwins(cascade, notValid)

        assertEquals(1, result.ops.filterIsInstance<MigrationOp.AddForeignKey>().size)
        assertEquals(2, result.manual.filterIsInstance<MigrationOp.DropForeignKey>().size)
    }
}
