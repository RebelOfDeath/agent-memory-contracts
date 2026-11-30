package formalcontracts.contract

import formalcontracts.model.MemoryClass
import formalcontracts.model.FormalSlot
import formalcontracts.policy.AgentMemoryPolicy
import formalcontracts.policy.LongTermMemoryPolicy
import formalcontracts.policy.PersistencePolicy
import formalcontracts.policy.PromptPolicy
import kotlinx.serialization.Serializable

/**
 * A complete formal memory-interface contract for an agent controller.
 *
 * A contract declares:
 * 1. The claimed [memoryClass] (Regular, StackScoped, CallReturn, or TC).
 * 2. The finite abstract [slots] that constitute the agent's bounded persistent state.
 * 3. Policies controlling which memory features of the host framework are permitted ([promptPolicy],
 *    [persistencePolicy], [agentMemoryPolicy], [longTermMemoryPolicy]).
 * 4. Per-tool declarations ([toolDeclarations]) including guards and abstractions.
 * 5. A finite control-flow graph declaration ([graphContract]).
 * 6. Optional stack/call-return structure ([stackContract], [callReturnContract]).
 * 7. Temporal [properties] that the conformance checker and model exporter will verify.
 *
 * Construct contracts via the [formalContract] DSL function.
 */
@Serializable
public data class FormalContract(
    val id: String,
    val memoryClass: MemoryClass,
    val slots: List<FormalSlot>,
    val promptPolicy: PromptPolicy,
    val persistencePolicy: PersistencePolicy,
    val agentMemoryPolicy: AgentMemoryPolicy,
    val longTermMemoryPolicy: LongTermMemoryPolicy,
    val toolDeclarations: Map<String, FormalToolDeclaration>,
    val graphContract: GraphContract,
    val stackContract: StackContract? = null,
    val callReturnContract: CallReturnContract? = null,
    val properties: List<PropertyContract> = emptyList()
) {
    init {
        require(id.isNotBlank()) { "Contract id must not be blank" }
        val slotNames = slots.map { it.name }
        require(slotNames.size == slotNames.toSet().size) {
            "Slot names must be unique"
        }
        val propertyNames = properties.map { it.name }
        require(propertyNames.size == propertyNames.toSet().size) {
            "Property names must be unique"
        }
    }

    /** Returns the slot with the given name, or null if not declared. */
    public fun slot(name: String): FormalSlot? = slots.firstOrNull { it.name == name }

    /** Returns all tool declarations with [ToolEffect.IrreversibleExternal] effect. */
    public fun irreversibleTools(): List<FormalToolDeclaration> =
        toolDeclarations.values.filter { it.effect == ToolEffect.IrreversibleExternal }
}
