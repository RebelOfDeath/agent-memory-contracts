package formalcontracts.model

import kotlinx.serialization.Serializable

/**
 * Classifies an agent controller architecture by the persistent memory interface it enforces.
 *
 * Corresponds to the hierarchy established in the paper:
 * - [Regular]: bounded persistent memory → finite-state probabilistic model
 * - [StackScoped]: single LIFO stack → pushdown model
 * - [CallReturn]: stack with visible call/return labels → visibly pushdown model
 * - [TC]: unbounded read/write store → recursively enumerable trace support
 */
@Serializable
public enum class MemoryClass {
    /** Constant-bounded persistent memory encoded into finite control states. */
    Regular,

    /** Single unbounded LIFO stack; arbitrary push/pop permitted. */
    StackScoped,

    /** Single LIFO stack where stack action is determined by visible interaction label. */
    CallReturn,

    /** Unbounded, arbitrarily readable and writable persistent store. */
    TC,

    /** Classification has not been determined yet. */
    Unknown
}
