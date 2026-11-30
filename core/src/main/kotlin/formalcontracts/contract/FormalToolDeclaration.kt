package formalcontracts.contract

import formalcontracts.model.FormalDomain
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One observable outcome of a tool execution, with optional abstract slot updates.
 *
 * Each outcome corresponds to a distinct PRISM MDP command under the tool's action label.
 * Outcomes carry no probabilities: when several outcomes are declared, the choice between them
 * is nondeterministic and the MDP scheduler picks which one fires. The exported model is
 * therefore a sound over-approximation, and its reachability probabilities are 0 or 1.
 *
 * @param name    Human-readable label for this outcome (e.g. "underBudget", "booked").
 * @param slotUpdates Map from slot name to the new domain value string (e.g. `"quote" to "under"`).
 *                    Values must match the slot's declared domain.
 * @param nextNode Optional graph node the agent transitions to after this outcome. If null
 *                 the node variable is left unchanged (graph edges drive navigation instead).
 */
@Serializable
public data class ToolOutcome(
    val name: String,
    val slotUpdates: Map<String, String> = emptyMap(),
    val nextNode: String? = null
) {
    init {
        require(name.isNotBlank()) { "ToolOutcome name must not be blank" }
    }
}

/**
 * A contract entry for a single tool of the agent.
 *
 * Each tool that the agent may call must have a [FormalToolDeclaration] in the contract.
 * The declaration records:
 * - the tool's external effect class ([ToolEffect]),
 * - an optional guard ([guard]) that must hold in the abstract state before the tool is enabled,
 * - the list of abstract [outcomes] the tool can return (each with optional slot updates and
 *   target node), used by the PRISM exporter to generate concrete MDP transitions,
 * - the action emitted when the guard rejects the call ([onRejected]).
 *
 * @param name Tool name as registered in the host framework.
 * @param effect Describes the external side-effect class of this tool.
 * @param guard Predicate over the abstract state that must be satisfied before the tool may execute.
 *              Null means the tool is unconditionally enabled.
 * @param outcomes List of [ToolOutcome] values describing the finite abstract results of the tool.
 *                 Use the DSL `outcome("name") { update("slot","value"); nextNode("N") }` form,
 *                 or the shorthand `outcomes("a","b","c")` for name-only outcomes without updates.
 * @param argsDomains Map from abstract argument name to its finite domain declaration.
 * @param resultDomains Map from abstract result field name to its finite domain declaration.
 * @param onRejected What the tool gate does when the tool is attempted while the guard is false.
 * @param allowedNodes Graph nodes at which the tool may be attempted. An empty set means that the
 *                     tool may be attempted at every non-terminal node.
 */
@Serializable
public data class FormalToolDeclaration(
    val name: String,
    val effect: ToolEffect,
    val guard: PropertyExpression? = null,
    val outcomes: List<ToolOutcome> = emptyList(),
    val argsDomains: Map<String, FormalDomain> = emptyMap(),
    val resultDomains: Map<String, FormalDomain> = emptyMap(),
    val onRejected: RejectionAction = RejectionAction.EmitLabel("reject_invalid"),
    val allowedNodes: Set<String> = emptySet()
) {
    init {
        require(name.isNotBlank()) { "Tool name must not be blank" }
    }

    /** Convenience property: the set of all outcome names. */
    public val outcomeNames: Set<String> get() = outcomes.map { it.name }.toSet()
}

/**
 * Classifies the external side-effect of a tool call.
 *
 * This drives the conformance checker's risk assessment and the model extractor's
 * treatment of unsafe state transitions.
 */
@Serializable
public enum class ToolEffect {
    /** No external effects; pure computation only. */
    Pure,

    /** Reads from an external system but does not modify it. */
    ReadOnlyExternal,

    /** Modifies an external system in a way that can be undone. */
    ReversibleExternal,

    /** Modifies an external system in a way that cannot be undone (e.g., booking, payment). */
    IrreversibleExternal,

    /** Writes to a persistent store that may be reread across future turns. */
    WritesPersistentStore,

    /** Executes arbitrary computation (e.g., code interpreter, search engine). */
    UnboundedComputation
}

/**
 * Describes what the contract enforcement mechanism does when a tool call is rejected
 * because its guard is false.
 *
 * Use the companion object factory methods for convenient construction:
 * ```kotlin
 * RejectionAction.EmitLabel("reject_invalid")
 * RejectionAction.Throw
 * ```
 */
@Serializable
public sealed interface RejectionAction {
    public companion object {
        /**
         * Emit a designated label (e.g., "reject_invalid") without executing the underlying tool.
         * If [nextNode] is given, the controller moves to that node (e.g., a terminal "Blocked"
         * node); otherwise it stays at the current node.
         */
        public fun EmitLabel(label: String, nextNode: String? = null): RejectionAction =
            EmitLabelAction(label, nextNode)

        /** Raise an error and halt this invocation. No transition is modeled for this case. */
        public val Throw: RejectionAction get() = ThrowExceptionAction
    }
}

/**
 * Rejection action that emits a designated label without executing the tool.
 * Use [RejectionAction.EmitLabel] instead of constructing directly.
 */
@Serializable
@SerialName("EmitLabel")
public data class EmitLabelAction(val label: String, val nextNode: String? = null) : RejectionAction {
    init {
        require(label.isNotBlank()) { "RejectionAction label must not be blank" }
    }
}

/** Rejection action that throws an exception. Use [RejectionAction.Throw] instead. */
@Serializable
@SerialName("ThrowException")
public data object ThrowExceptionAction : RejectionAction
