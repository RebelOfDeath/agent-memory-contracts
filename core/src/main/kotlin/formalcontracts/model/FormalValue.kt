package formalcontracts.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A concrete value drawn from a [FormalDomain].
 * Used to represent initial slot values and to express predicates in property contracts.
 */
@Serializable
public sealed interface FormalValue

/** Boolean value from [BoolDomain]. */
@Serializable
@SerialName("Bool")
public data class BoolValue(public val value: Boolean) : FormalValue

/**
 * Named symbol value from an [EnumDomain] or [FiniteSymbolDomain].
 * The [name] must be a member of the slot's declared domain.
 */
@Serializable
@SerialName("Symbol")
public data class SymbolValue(public val name: String) : FormalValue

/** Integer value from an [IntRangeDomain]. */
@Serializable
@SerialName("Int")
public data class IntValue(public val value: Int) : FormalValue
