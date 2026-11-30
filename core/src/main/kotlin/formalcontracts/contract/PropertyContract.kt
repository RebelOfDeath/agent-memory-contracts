package formalcontracts.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A temporal property declared over the interaction traces of the agent.
 *
 * Properties are expressed in terms of [PropertyExpression] predicates over abstract states
 * and actions. They map directly to PRISM/Storm queries in the exported verification model.
 *
 * @param name Unique identifier used as the label in the exported model (e.g., "actual_bad").
 * @param type Whether this is a [PropertyType.Safety] or [PropertyType.Reachability] property.
 * @param expression Predicate that must hold at the violating or goal state.
 */
@Serializable
public data class PropertyContract(
    val name: String,
    val type: PropertyType,
    val expression: PropertyExpression
) {
    init {
        require(name.isNotBlank()) { "Property name must not be blank" }
    }
}

/** Distinguishes the temporal modality of a [PropertyContract]. */
@Serializable
public enum class PropertyType {
    /**
     * Safety property: a bad state must never be reached.
     * Generates `Pmax=?[F "name"]` and the expected result is 0.
     */
    Safety,

    /**
     * Reachability property: a goal or diagnostic state may eventually be reached.
     * Generates `Pmax=?[F "name"]` as an observable quantity.
     */
    Reachability
}

// ---------------------------------------------------------------------------
// Property Expression DSL
// ---------------------------------------------------------------------------

/**
 * A boolean predicate that can be evaluated against an abstract agent state.
 * Expressions are combined with [AndExpr], [OrExpr], and [NotExpr] to form
 * compound predicates that map to PRISM labels.
 */
@Serializable
public sealed interface PropertyExpression

/** True when the most recently emitted action matches [actionName]. */
@Serializable
@SerialName("Action")
public data class ActionPredicate(val actionName: String) : PropertyExpression

/**
 * True when slot [slotName] holds [value] (represented as its symbol/bool/int string form).
 */
@Serializable
@SerialName("SlotEq")
public data class SlotEquals(val slotName: String, val value: String) : PropertyExpression

/** True when the current node is in [nodeNames]. */
@Serializable
@SerialName("NodeIn")
public data class NodeInSet(val nodeNames: Set<String>) : PropertyExpression

/** Logical conjunction. */
@Serializable
@SerialName("And")
public data class AndExpr(
    val left: PropertyExpression,
    val right: PropertyExpression
) : PropertyExpression

/** Logical disjunction. */
@Serializable
@SerialName("Or")
public data class OrExpr(
    val left: PropertyExpression,
    val right: PropertyExpression
) : PropertyExpression

/** Logical negation. */
@Serializable
@SerialName("Not")
public data class NotExpr(val expr: PropertyExpression) : PropertyExpression

// ---------------------------------------------------------------------------
// Operator extensions for readable DSL
// ---------------------------------------------------------------------------

/** Combines two expressions with logical AND. */
public infix fun PropertyExpression.and(other: PropertyExpression): PropertyExpression =
    AndExpr(this, other)

/** Combines two expressions with logical OR. */
public infix fun PropertyExpression.or(other: PropertyExpression): PropertyExpression =
    OrExpr(this, other)

/** Negates this expression. */
public fun not(expr: PropertyExpression): PropertyExpression = NotExpr(expr)

/** Creates an [ActionPredicate] for the given action name. */
public fun action(name: String): PropertyExpression = ActionPredicate(name)

/** Creates a [SlotEquals] predicate. */
public fun slotEq(slotName: String, value: String): PropertyExpression =
    SlotEquals(slotName, value)

/** Creates a [SlotEquals] predicate with a boolean value. */
public fun slotEq(slotName: String, value: Boolean): PropertyExpression =
    SlotEquals(slotName, value.toString())

/** Creates a [NodeInSet] predicate. */
public fun nodeIn(vararg names: String): PropertyExpression = NodeInSet(names.toSet())
