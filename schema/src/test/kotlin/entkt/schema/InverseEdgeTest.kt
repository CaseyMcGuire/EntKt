package entkt.schema

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class InverseOwner : EntSchema("inverse_owners", clientName = "inverseOwners") {
    override val id = EntId.long()
    val pets by hasMany<InversePet>()
}

private class InversePet : EntSchema("inverse_pets", clientName = "inversePets") {
    override val id = EntId.long()
    val owner by belongsTo<InverseOwner>("owner_id").inverse(InverseOwner::pets)
    val sitter by belongsTo<InverseOwner>("sitter_id")
}

class InverseEdgeTest {
    @Test
    fun `an edge's inverse is found from either side, and a belongsTo that names none has none`() {
        val owner = InverseOwner()
        val pet = InversePet()
        EntSchema.resolveEdges(listOf(owner, pet))
        val petsEdge = owner.edges().single { it.name == "pets" }
        val ownerEdge = pet.edges().single { it.name == "owner" }
        val sitterEdge = pet.edges().single { it.name == "sitter" }

        assertEquals("owner", owner.findInverseEdge(petsEdge)?.name)
        assertEquals(listOf("owner"), owner.findInverseBelongsToEdges(petsEdge).map { it.name })
        assertEquals("pets", pet.findInverseEdge(ownerEdge)?.name)
        assertNull(pet.findInverseEdge(sitterEdge))
    }
}
