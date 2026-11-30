package formalcontracts.policy

import kotlinx.serialization.Serializable

/**
 * Governs how the agent may use the persistence and checkpoint mechanism of the host framework.
 *
 * For Regular contracts, safe options are [PersistenceMode.Disabled] or
 * [PersistenceMode.AbstractStateOnly]. [PersistenceMode.FullCheckpointAllowed]
 * is unsafe unless all checkpointed fields are themselves finite-abstracted.
 *
 * @param mode The overall persistence strategy.
 * @param allowedProviderKinds Which persistence provider implementations are permitted.
 * @param allowMessageHistoryInCheckpoint Whether raw message history may be stored.
 * @param allowCurrentNode Whether the current node name may be stored.
 * @param allowCurrentNodeInput Whether the current node's input may be stored.
 * @param allowTimestamp Whether wall-clock timestamps may be stored.
 */
@Serializable
public data class PersistencePolicy(
    val mode: PersistenceMode = PersistenceMode.Disabled,
    val allowedProviderKinds: Set<PersistenceProviderKind> = setOf(PersistenceProviderKind.NoPersistence),
    val allowMessageHistoryInCheckpoint: Boolean = false,
    val allowCurrentNode: Boolean = true,
    val allowCurrentNodeInput: Boolean = false,
    val allowTimestamp: Boolean = true
) {
    public companion object {
        /** No persistence at all. Safe for Regular contracts. */
        public val Disabled: PersistencePolicy = PersistencePolicy(mode = PersistenceMode.Disabled)

        /**
         * Only abstract state (finite slots + current node) may be persisted.
         * Safe for Regular contracts when slot domains are finite.
         */
        public val AbstractStateOnly: PersistencePolicy = PersistencePolicy(
            mode = PersistenceMode.AbstractStateOnly,
            allowedProviderKinds = setOf(PersistenceProviderKind.InMemory, PersistenceProviderKind.File),
            allowMessageHistoryInCheckpoint = false,
            allowCurrentNode = true,
            allowCurrentNodeInput = false
        )
    }
}

/** Determines what may be persisted across agent restarts. */
@Serializable
public enum class PersistenceMode {
    /** No checkpointing; each run starts fresh. */
    Disabled,

    /** Only the finite abstract state (declared slots + current node) is checkpointed. */
    AbstractStateOnly,

    /** Full checkpoint (including message history) is permitted; Regular-unsafe unless abstracted. */
    FullCheckpointAllowed
}

/** Identifies the kind of persistence provider backing the checkpoint store. */
@Serializable
public enum class PersistenceProviderKind {
    /** No-op provider; nothing is actually stored. */
    NoPersistence,

    /** In-process in-memory store (state lost on restart). */
    InMemory,

    /** Local file-system provider. */
    File,

    /** Any custom or external persistence provider. */
    Custom
}
