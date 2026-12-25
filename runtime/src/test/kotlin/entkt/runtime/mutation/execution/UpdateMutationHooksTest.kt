@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.mutation.execution

import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping
import entkt.runtime.hook.ActionHook
import entkt.runtime.hook.TransformingHook
import entkt.runtime.mutation.BeforeSaveHookState
import entkt.runtime.mutation.BeforeUpdateHookState
import entkt.runtime.mutation.UpdateMutationDraft
import entkt.runtime.mutation.UpdateMutationRequest
import entkt.runtime.mutation.UpdatePendingEdges
import entkt.runtime.mutation.UpdateRuleInput
import entkt.runtime.privacy.TestViewer
import entkt.runtime.privacy.ViewerContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class UpdateMutationHooksTest {
    private data class Widget(
        override val id: Long,
        val description: String,
    ) : EntEntity.LongId

    private val mapping = object : EntityMapping<Widget> {
        override val entityName = "Widget"
        override val clientName = "widgets"
        override val entityClass = Widget::class
        override val table = "widgets"
        override fun decode(row: Map<String, Any?>): Widget = error("No decoding in hook tests")
        override fun edgeByStorageName(storageName: String) = null
    }

    private data class PendingEdges(val description: String) : UpdatePendingEdges<Widget>

    private data class BeforeSaveState(val description: String) : BeforeSaveHookState<Widget>

    private data class BeforeUpdateState(val description: String) : BeforeUpdateHookState<Widget>

    private data class Draft(val description: String) : UpdateMutationDraft<Widget>

    private class RuleInput : UpdateRuleInput<Widget>

    /** Callbacks for these tests: the hooks call only the two hook-state conversions. */
    private abstract class HookStateCallbacks :
        UpdateMutationCallbacks<
            TestViewer,
            Draft,
            Widget,
            PendingEdges,
            BeforeSaveState,
            BeforeUpdateState,
            RuleInput,
        > {
        override fun capturePendingEdges(draft: Draft): PendingEdges = error("The hooks do not call this")

        override fun buildRuleInput(
            request: UpdateMutationRequest<Draft>,
            before: Widget,
            pendingEdges: PendingEdges,
            hookState: BeforeUpdateState,
            scope: UpdatePreparationScope,
        ): UpdatePreparation<RuleInput> = error("The hooks do not call this")

        override fun persistRelationships(
            request: UpdateMutationRequest<Draft>,
            state: RuleInput,
            writes: UpdateWriteTracker,
        ) {
            error("The hooks do not call this")
        }
    }

    @Test
    fun `before phases convert and transform state in lifecycle order`() {
        val events = mutableListOf<String>()
        val expectedViewerContext = ViewerContext.AsViewer(TestViewer.User(7L))
        val hooks = UpdateMutationHooks(
            callbacks = object : HookStateCallbacks() {
                override fun toBeforeSaveState(draft: Draft): BeforeSaveState {
                    events += "convert-save:${draft.description}"
                    return BeforeSaveState(draft.description)
                }

                override fun toBeforeUpdateState(
                    viewerContext: ViewerContext<TestViewer>,
                    before: Widget,
                    pendingEdges: PendingEdges,
                    beforeSaveState: BeforeSaveState,
                ): BeforeUpdateState {
                    assertSame(expectedViewerContext, viewerContext)
                    events +=
                        "convert-update:${before.description}:${pendingEdges.description}:" +
                            beforeSaveState.description
                    return BeforeUpdateState(beforeSaveState.description)
                }
            },
            beforeSave = listOf(
                TransformingHook { state ->
                    events += "before-save:${state.description}"
                    BeforeSaveState("${state.description}-save")
                },
            ),
            beforeUpdate = listOf(
                TransformingHook { state ->
                    events += "before-update:${state.description}"
                    BeforeUpdateState("${state.description}-update")
                },
            ),
            afterUpdate = emptyList(),
        )

        val result = hooks.runBefore(
            entity = mapping,
            viewerContext = expectedViewerContext,
            draft = Draft("draft"),
            before = Widget(1L, "entity"),
            pendingEdges = PendingEdges("edges"),
        )

        assertEquals("draft-save-update", result.description)
        assertEquals(
            listOf(
                "convert-save:draft",
                "before-save:draft",
                "convert-update:entity:edges:draft-save",
                "before-update:draft-save",
            ),
            events,
        )
    }

    @Test
    fun `after phase runs the supplied hooks with the updated entity`() {
        val seen = mutableListOf<Widget>()
        val hooks = UpdateMutationHooks(
            callbacks = object : HookStateCallbacks() {
                override fun toBeforeSaveState(draft: Draft) = BeforeSaveState("unused")

                override fun toBeforeUpdateState(
                    viewerContext: ViewerContext<TestViewer>,
                    before: Widget,
                    pendingEdges: PendingEdges,
                    beforeSaveState: BeforeSaveState,
                ) = BeforeUpdateState("unused")
            },
            beforeSave = emptyList(),
            beforeUpdate = emptyList(),
            afterUpdate = listOf(ActionHook(seen::add)),
        )

        val updated = Widget(1L, "updated")
        hooks.runAfter(updated)

        assertEquals(listOf(updated), seen)
    }
}
