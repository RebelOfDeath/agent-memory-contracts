package formalcontracts.policy

import formalcontracts.model.FormalDomain
import kotlinx.serialization.Serializable

/**
 * Governs how the agent may use the agent-memory (fact store) feature of the host framework.
 *
 * For Regular contracts:
 * - [AgentMemoryMode.Disabled] is always safe.
 * - [AgentMemoryMode.FiniteFactsOnly] is safe when every loaded fact maps to a declared
 *   finite domain ([FormalDomain.isFinite] == true) and neither [allowLoadAll] nor
 *   [allowAutoDetectFacts] is set.
 * - [AgentMemoryMode.Unrestricted] requires TC classification or explicit abstraction.
 *
 * @param mode Overall access mode for AgentMemory.
 * @param allowedConcepts Concept names permitted; empty means all are forbidden.
 * @param allowedSubjects Subject names permitted; empty means all are forbidden.
 * @param allowedScopes Scope names permitted; empty means all are forbidden.
 * @param finiteFacts Map from fact name to its declared finite domain.
 * @param allowLoadAll Whether the agent may load all facts at once (potentially unbounded).
 * @param allowAutoDetectFacts Whether auto-detection of facts from history is allowed.
 */
@Serializable
public data class AgentMemoryPolicy(
    val mode: AgentMemoryMode = AgentMemoryMode.Disabled,
    val allowedConcepts: Set<String> = emptySet(),
    val allowedSubjects: Set<String> = emptySet(),
    val allowedScopes: Set<String> = emptySet(),
    val finiteFacts: Map<String, FormalDomain> = emptyMap(),
    val allowLoadAll: Boolean = false,
    val allowAutoDetectFacts: Boolean = false
) {
    public companion object {
        /** AgentMemory completely disabled. Safe for Regular contracts. */
        public val Disabled: AgentMemoryPolicy = AgentMemoryPolicy(mode = AgentMemoryMode.Disabled)

        /** Unrestricted AgentMemory. Only safe for TC classification. */
        public val Unrestricted: AgentMemoryPolicy = AgentMemoryPolicy(
            mode = AgentMemoryMode.Unrestricted,
            allowLoadAll = true,
            allowAutoDetectFacts = true
        )
    }
}

/** Controls the scope of AgentMemory access. */
@Serializable
public enum class AgentMemoryMode {
    /** Agent cannot read or write AgentMemory. */
    Disabled,

    /**
     * Agent may only read/write facts that are declared in [AgentMemoryPolicy.finiteFacts]
     * and map to a finite domain. LoadAll and auto-detection are not allowed.
     */
    FiniteFactsOnly,

    /** Agent may use AgentMemory without restriction; generally implies TC. */
    Unrestricted
}
