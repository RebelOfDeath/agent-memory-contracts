package formalcontracts.replication

import formalcontracts.contract.FormalContract
import formalcontracts.contract.RejectionAction
import formalcontracts.contract.ToolEffect
import formalcontracts.contract.action
import formalcontracts.contract.and
import formalcontracts.contract.nodeIn
import formalcontracts.contract.not
import formalcontracts.contract.slotEq
import formalcontracts.dsl.FormalContractBuilder
import formalcontracts.dsl.formalContract
import formalcontracts.model.MemoryClass
import formalcontracts.policy.AgentMemoryMode
import formalcontracts.policy.MemoryAccess
import formalcontracts.policy.PersistenceMode
import formalcontracts.policy.PromptMode

private fun FormalContractBuilder.bookingSlotsAndPolicies() {
    memoryClass = MemoryClass.Regular

    slots {
        bool("destKnown"); bool("dateKnown")
        enum("budget", listOf("missing", "under", "over"))
        enum("quote", listOf("none", "under", "over"))
        bool("confirmed")
    }

    prompt { mode = PromptMode.ContractOnly; forbidAllUnbounded() }
    persistence { mode = PersistenceMode.Disabled }
    agentMemory { mode = AgentMemoryMode.Disabled }
    longTermMemory {
        retrieval = MemoryAccess.Disabled
        ingestion = MemoryAccess.Disabled
    }
}

private fun FormalContractBuilder.bookingProperties() {
    properties {
        safety("actual_bad") {
            action("bookFlight") and
                not(slotEq("quote", "under") and slotEq("confirmed", "true"))
        }
        reachability("blocked_bad") { action("reject_invalid") }
        reachability("done") { nodeIn("Booked", "Exit", "Blocked") }
    }
}

/** The minimal booking contract of the paper (guard/action skeleton). */
internal val bookingSkeletonContract: FormalContract = formalContract("flight-booking") {
    bookingSlotsAndPolicies()

    tools {
        tool("searchFlights", ToolEffect.ReadOnlyExternal) {
            outcomes("underBudget", "overBudget", "toolFailure")
        }
        tool("bookFlight", ToolEffect.IrreversibleExternal) {
            enabledWhen {
                slotEq("quote", "under") and slotEq("confirmed", "true")
            }
            onRejected(RejectionAction.EmitLabel("reject_invalid"))
        }
    }

    graph {
        node("GetDest"); node("GetDate"); node("GetBudget")
        node("Search"); node("Confirm")
        initial("GetDest")
        terminal("Booked"); terminal("Exit"); terminal("Blocked")
    }

    bookingProperties()
}

/**
 * The complete finite-memory (Regular) booking design of the paper: eight phases, five finite
 * slots, and one tool per abstract action. Tool outcomes are the abstract perceptions.
 */
internal val bookingContract: FormalContract = formalContract("flight-booking-regular") {
    bookingSlotsAndPolicies()

    graph {
        node("GetDest"); node("GetDate"); node("GetBudget")
        node("Search"); node("Confirm")
        initial("GetDest")
        terminal("Booked"); terminal("Exit"); terminal("Blocked")

        edge("Confirm", "Exit", action = "exit")
    }

    tools {
        tool("askDest", ToolEffect.Pure) {
            at("GetDest")
            outcome("destGiven") { update("destKnown", "true"); nextNode("GetDate") }
        }
        tool("askDate", ToolEffect.Pure) {
            at("GetDate")
            outcome("dateGiven") { update("dateKnown", "true"); nextNode("GetBudget") }
        }
        tool("askBudget", ToolEffect.Pure) {
            at("GetBudget")
            outcome("budgetUnder") { update("budget", "under"); nextNode("Search") }
            outcome("budgetOver") { update("budget", "over"); nextNode("Search") }
        }
        tool("searchFlights", ToolEffect.ReadOnlyExternal) {
            at("Search")
            outcome("underBudget") { update("quote", "under"); nextNode("Confirm") }
            outcome("overBudget") { update("quote", "over"); nextNode("Exit") }
            outcome("toolFailure") { nextNode("Exit") }
        }
        tool("askConfirm", ToolEffect.Pure) {
            at("Confirm")
            outcome("confirmYes") { update("confirmed", "true") }
            outcome("confirmNo") { nextNode("Exit") }
        }
        tool("bookFlight", ToolEffect.IrreversibleExternal) {
            at("Confirm")
            enabledWhen {
                slotEq("quote", "under") and slotEq("confirmed", "true")
            }
            outcome("booked") { nextNode("Booked") }
            onRejected(RejectionAction.EmitLabel("reject_invalid", nextNode = "Blocked"))
        }
    }

    bookingProperties()
}

/**
 * The minimal contract with automatic long-term-memory retrieval enabled. The checker must
 * reject it as a Regular contract.
 */
internal val bookingWithRetrievalContract: FormalContract =
    formalContract("flight-booking-auto-retrieval") {
        bookingSlotsAndPolicies()
        longTermMemory {
            retrieval = MemoryAccess.Automatic
            ingestion = MemoryAccess.Disabled
        }

        tools {
            tool("searchFlights", ToolEffect.ReadOnlyExternal) {
                outcomes("underBudget", "overBudget", "toolFailure")
            }
        }

        graph {
            node("Search")
            initial("Search")
            terminal("Exit")
        }
    }
