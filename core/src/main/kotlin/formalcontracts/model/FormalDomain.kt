package formalcontracts.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Represents the value domain of a formal slot.
 *
 * Finite domains ([BoolDomain], [EnumDomain], [FiniteSymbolDomain], [IntRangeDomain]) are safe
 * for Regular contracts because they yield a bounded state-space contribution.
 * [UnboundedStringDomain] is only safe when the value is never control-relevant or is
 * immediately abstracted into a finite domain before any control decision.
 */
@Serializable
public sealed interface FormalDomain {
    /** Number of possible values, or null for unbounded domains. */
    public val size: Long?

    /** Returns true when this domain has a finite, known size. */
    public val isFinite: Boolean get() = size != null
}

/** Two-valued Boolean domain {false, true}. Size = 2. */
@Serializable
@SerialName("Bool")
public data object BoolDomain : FormalDomain {
    override val size: Long = 2L
}

/**
 * Finite set of named symbols (e.g. enum values represented as strings).
 * Size equals the number of symbols.
 */
@Serializable
@SerialName("Enum")
public data class EnumDomain(
    public val symbols: List<String>
) : FormalDomain {
    init {
        require(symbols.isNotEmpty()) { "EnumDomain must have at least one symbol" }
        require(symbols.size == symbols.toSet().size) { "EnumDomain symbols must be distinct" }
    }

    override val size: Long get() = symbols.size.toLong()
}

/**
 * Arbitrary finite set of string symbols.
 * Semantically similar to [EnumDomain] but unordered and constructed from a set.
 */
@Serializable
@SerialName("FiniteSymbol")
public data class FiniteSymbolDomain(
    public val symbols: Set<String>
) : FormalDomain {
    init {
        require(symbols.isNotEmpty()) { "FiniteSymbolDomain must have at least one symbol" }
    }

    override val size: Long get() = symbols.size.toLong()
}

/**
 * Integer range domain [min, max] (inclusive on both ends).
 * Size = max - min + 1.
 */
@Serializable
@SerialName("IntRange")
public data class IntRangeDomain(
    public val min: Int,
    public val max: Int
) : FormalDomain {
    init {
        require(min <= max) { "IntRangeDomain: min ($min) must be <= max ($max)" }
    }

    override val size: Long get() = (max - min + 1).toLong()
}

/**
 * Unbounded string domain.
 *
 * A slot with this domain is not safe for Regular contracts unless the value
 * is never used in a control-relevant way or is explicitly abstracted before
 * any control decision is made.
 */
@Serializable
@SerialName("UnboundedString")
public data object UnboundedStringDomain : FormalDomain {
    override val size: Long? = null
}
