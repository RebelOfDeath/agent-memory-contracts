package formalcontracts.model

import kotlinx.serialization.Serializable

/**
 * A declared persistent memory slot in a formal contract.
 *
 * Each slot has a [name], a [domain] that bounds its possible values, and an optional [initial]
 * value used as the starting point before any agent step. For Regular contracts, every
 * control-relevant slot must have a finite domain (i.e. [FormalDomain.isFinite] == true).
 *
 * @param name Unique slot identifier within the contract.
 * @param domain The set of values this slot may hold.
 * @param initial Optional starting value; must be compatible with [domain] when provided.
 */
@Serializable
public data class FormalSlot(
    val name: String,
    val domain: FormalDomain,
    val initial: FormalValue? = null
) {
    init {
        require(name.isNotBlank()) { "Slot name must not be blank" }
        if (initial != null) {
            requireCompatible(initial, domain)
        }
    }
}

private fun requireCompatible(value: FormalValue, domain: FormalDomain) {
    when {
        value is BoolValue && domain !is BoolDomain ->
            error("BoolValue requires BoolDomain, got $domain")
        value is SymbolValue && domain is EnumDomain && value.name !in domain.symbols ->
            error("SymbolValue '${value.name}' not in EnumDomain ${domain.symbols}")
        value is SymbolValue && domain is FiniteSymbolDomain && value.name !in domain.symbols ->
            error("SymbolValue '${value.name}' not in FiniteSymbolDomain ${domain.symbols}")
        value is IntValue && domain is IntRangeDomain && (value.value < domain.min || value.value > domain.max) ->
            error("IntValue ${value.value} out of IntRangeDomain [${domain.min}, ${domain.max}]")
        else -> Unit // either compatible or un-checkable (UnboundedStringDomain + SymbolValue)
    }
}
