package formalcontracts

import formalcontracts.certificate.CertificateStatus
import formalcontracts.certificate.ContractViolationCode
import formalcontracts.checker.FormalConformanceChecker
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
import formalcontracts.export.PrismModelExporter
import formalcontracts.model.MemoryClass
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for the transition semantics of the exported model and for the checker rules that keep
 * the export faithful to the contract.
 */
class ContractSemanticsTest {

    private val exporter = PrismModelExporter()
    private val checker = FormalConformanceChecker()

    private fun contract(block: FormalContractBuilder.() -> Unit): FormalContract =
        formalContract("semantics") {
            memoryClass = MemoryClass.Regular
            slots {
                enum("quote", listOf("none", "under", "over"))
                bool("confirmed")
            }
            prompt { forbidAllUnbounded() }
            block()
        }

    private fun guarded(): FormalContract = contract {
        graph {
            node("Search"); node("Confirm")
            initial("Search")
            terminal("Booked"); terminal("Blocked")
            edge("Search", "Confirm", action = "proceed")
        }
        tools {
            tool("search", ToolEffect.ReadOnlyExternal) {
                at("Search")
                outcome("under") { update("quote", "under"); nextNode("Confirm") }
            }
            tool("book", ToolEffect.IrreversibleExternal) {
                at("Confirm")
                enabledWhen { slotEq("quote", "under") and slotEq("confirmed", "true") }
                outcome("booked") { nextNode("Booked") }
                onRejected(RejectionAction.EmitLabel("reject_invalid", nextNode = "Blocked"))
            }
        }
        properties {
            safety("bad") {
                action("book") and not(slotEq("quote", "under") and slotEq("confirmed", "true"))
            }
            reachability("blocked") { action("reject_invalid") }
            reachability("proceeded") { action("proceed") }
        }
    }

    private fun commands(model: String, label: String): List<String> =
        model.lines().map { it.trim() }.filter { it.startsWith("[$label]") }

    // ---------------------------------------------------------------- exporter

    @Test
    fun propertyQueriesAreTerminatedBySemicolons() {
        val queries = exporter.exportProperties(guarded()).lines().filter { it.startsWith("Pmax") }
        assertEquals(3, queries.size)
        assertTrue(queries.all { it.endsWith("];") }, "Storm requires ';' after each query: $queries")
    }

    @Test
    fun toolCommandsAreRestrictedToTheirNodes() {
        val model = exporter.exportModel(guarded())
        // Node order: Search=0, Confirm=1, Blocked=2, Booked=3.
        assertTrue(commands(model, "search").single().startsWith("[search] node=0 & !node_terminal ->"))
        assertTrue(commands(model, "book").single().startsWith("[book] node=1 & !node_terminal & ("))
    }

    @Test
    fun rejectionIsEmittedOnlyForGuardedToolsAndMovesToTheDeclaredNode() {
        val model = exporter.exportModel(guarded())
        val rejections = commands(model, "reject_invalid")
        assertEquals(1, rejections.size, "Only the guarded tool has a rejection command: $rejections")
        val rejection = rejections.single()
        assertContains(rejection, "node=1 & !node_terminal & !((quote=1) & (confirmed=true))")
        assertContains(rejection, "(node'=2)")
        assertContains(rejection, "(last_action'=")
    }

    @Test
    fun unguardedToolHasNoRejectionCommand() {
        val model = exporter.exportModel(
            contract {
                graph { initial("S"); terminal("E") }
                tools { tool("search", ToolEffect.ReadOnlyExternal) { outcomes("a", "b") } }
                properties { reachability("searched") { action("search") } }
            }
        )
        assertTrue(commands(model, "reject_invalid").isEmpty())
        assertFalse(model.contains("reject_invalid"))
    }

    @Test
    fun terminalNodesAreAbsorbing() {
        val model = exporter.exportModel(guarded())
        assertContains(model, "[] node_terminal -> true;")
        assertContains(model, "formula node_terminal = node=2 | node=3;")
    }

    @Test
    fun contractWithoutTerminalNodesDefinesTheTerminalFormula() {
        val model = exporter.exportModel(
            contract {
                graph { initial("S") }
                tools { tool("search", ToolEffect.ReadOnlyExternal) }
            }
        )
        assertContains(model, "formula node_terminal = false;")
        assertFalse(model.contains("[] node_terminal -> true;"))
    }

    @Test
    fun edgeActionsAreRecordedInLastAction() {
        val model = exporter.exportModel(guarded())
        val proceed = commands(model, "proceed").single()
        assertContains(proceed, "(node'=1)")
        assertContains(proceed, "(last_action'=")
        assertFalse(model.contains("unknown action"))
    }

    @Test
    fun everyCommandHasASingleUpdateWithProbabilityOne() {
        val model = exporter.exportModel(guarded())
        val commandLines = model.lines().map { it.trim() }.filter { it.startsWith("[") }
        assertTrue(commandLines.isNotEmpty())
        assertTrue(commandLines.none { it.contains(" + ") || Regex("""->\s*[0-9.]+\s*:""").containsMatchIn(it) })
    }

    // ----------------------------------------------------------------- checker

    @Test
    fun wellFormedContractIsCertified() {
        val certificate = checker.check(guarded())
        assertEquals(CertificateStatus.Certified, certificate.status, certificate.violations.toString())
        // 4 nodes x 3 quote values x 2 confirmed values
        assertEquals(24L, certificate.stateSpaceBound)
    }

    private fun assertRejectedWith(code: ContractViolationCode, contract: FormalContract) {
        val certificate = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, certificate.status)
        assertTrue(
            certificate.violations.any { it.code == code },
            "Expected $code, got ${certificate.violations.map { it.code }}"
        )
    }

    @Test
    fun toolRestrictedToUndeclaredNodeIsRejected() = assertRejectedWith(
        ContractViolationCode.UNDECLARED_NODE,
        contract {
            graph { initial("S"); terminal("E") }
            tools { tool("search", ToolEffect.ReadOnlyExternal) { at("Nowhere") } }
        }
    )

    @Test
    fun rejectionToUndeclaredNodeIsRejected() = assertRejectedWith(
        ContractViolationCode.UNDECLARED_NODE,
        contract {
            graph { initial("S"); terminal("E") }
            tools {
                tool("book", ToolEffect.IrreversibleExternal) {
                    enabledWhen { slotEq("confirmed", "true") }
                    onRejected(RejectionAction.EmitLabel("reject_invalid", nextNode = "Nowhere"))
                }
            }
        }
    )

    @Test
    fun outcomeAssigningValueOutsideTheDomainIsRejected() = assertRejectedWith(
        ContractViolationCode.OUTCOME_INVALID_SLOT_VALUE,
        contract {
            graph { initial("S"); terminal("E") }
            tools {
                tool("search", ToolEffect.ReadOnlyExternal) {
                    outcome("cheap") { update("quote", "cheap") }
                }
            }
        }
    )

    @Test
    fun propertyOverUndeclaredSlotIsRejected() = assertRejectedWith(
        ContractViolationCode.UNRESOLVED_REFERENCE,
        contract {
            graph { initial("S"); terminal("E") }
            tools { tool("search", ToolEffect.ReadOnlyExternal) }
            properties { safety("bad") { slotEq("qoute", "under") } }
        }
    )

    @Test
    fun guardComparingWithValueOutsideTheDomainIsRejected() = assertRejectedWith(
        ContractViolationCode.UNRESOLVED_REFERENCE,
        contract {
            graph { initial("S"); terminal("E") }
            tools {
                tool("book", ToolEffect.IrreversibleExternal) {
                    enabledWhen { slotEq("quote", "cheap") }
                }
            }
        }
    )

    @Test
    fun propertyOverUndeclaredNodeOrActionIsRejected() {
        assertRejectedWith(
            ContractViolationCode.UNRESOLVED_REFERENCE,
            contract {
                graph { initial("S"); terminal("E") }
                tools { tool("search", ToolEffect.ReadOnlyExternal) }
                properties { reachability("done") { nodeIn("Finished") } }
            }
        )
        assertRejectedWith(
            ContractViolationCode.UNRESOLVED_REFERENCE,
            contract {
                graph { initial("S"); terminal("E") }
                tools { tool("search", ToolEffect.ReadOnlyExternal) }
                properties { safety("bad") { action("book") } }
            }
        )
    }

    // ------------------------------------------------------------- call-return

    private fun callReturn(partition: formalcontracts.dsl.CallReturnContractBuilder.() -> Unit): FormalContract =
        formalContract("delegation") {
            memoryClass = MemoryClass.CallReturn
            prompt { forbidAllUnbounded() }
            graph { initial("Plan"); terminal("Done") }
            stack { frameKind("Subtask") }
            callReturn(partition)
            tools {
                tool("delegate_flights", ToolEffect.Pure)
                tool("return", ToolEffect.Pure)
                tool("search", ToolEffect.ReadOnlyExternal)
            }
        }

    @Test
    fun completeCallReturnPartitionIsCertified() {
        val certificate = checker.check(
            callReturn { call("delegate_flights"); ret("return"); internal("search") }
        )
        assertEquals(CertificateStatus.Certified, certificate.status, certificate.violations.toString())
    }

    @Test
    fun actionOutsideTheCallReturnPartitionIsRejected() = assertRejectedWith(
        ContractViolationCode.CALL_RETURN_LABEL_MISMATCH,
        callReturn { call("delegate_flights"); ret("return") }
    )
}
