package formalcontracts

import formalcontracts.certificate.CertificateStatus
import formalcontracts.certificate.ContractViolationCode
import formalcontracts.checker.FormalConformanceChecker
import formalcontracts.contract.RejectionAction
import formalcontracts.contract.ToolEffect
import formalcontracts.contract.action
import formalcontracts.contract.and
import formalcontracts.contract.not
import formalcontracts.contract.slotEq
import formalcontracts.dsl.formalContract
import formalcontracts.model.MemoryClass
import formalcontracts.policy.AgentMemoryMode
import formalcontracts.policy.MemoryAccess
import formalcontracts.policy.PersistenceMode
import formalcontracts.policy.PromptMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FormalConformanceCheckerTest {

    private val checker = FormalConformanceChecker()

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private fun bookingContract(
        block: formalcontracts.dsl.FormalContractBuilder.() -> Unit = {}
    ) = formalContract("flight-booking") {
        memoryClass = MemoryClass.Regular

        slots {
            bool("destKnown", initial = false)
            bool("dateKnown", initial = false)
            enum("budget", listOf("missing", "under", "over"), initial = "missing")
            enum("quote", listOf("none", "under", "over"), initial = "none")
            bool("confirmed", initial = false)
        }

        prompt {
            mode = PromptMode.ContractOnly
            forbidAllUnbounded()
        }

        persistence { mode = PersistenceMode.Disabled }
        agentMemory { mode = AgentMemoryMode.Disabled }
        longTermMemory {
            retrieval = MemoryAccess.Disabled
            ingestion = MemoryAccess.Disabled
        }

        tools {
            tool("searchFlights", ToolEffect.ReadOnlyExternal) {
                outcomes("underBudget", "overBudget", "failure")
            }
            tool("bookFlight", ToolEffect.IrreversibleExternal) {
                enabledWhen { slotEq("quote", "under") and slotEq("confirmed", "true") }
                outcomes("booked")
                onRejected(RejectionAction.EmitLabel("reject_invalid"))
            }
        }

        graph {
            node("GetDest")
            node("GetDate")
            node("GetBudget")
            node("Search")
            node("Confirm")
            initial("GetDest")
            terminal("Booked")
            terminal("Exit")
            terminal("Blocked")
        }

        properties {
            safety("actual_bad") {
                action("bookFlight") and not(
                    slotEq("quote", "under") and slotEq("confirmed", "true")
                )
            }
            reachability("blocked_bad") { action("reject_invalid") }
            reachability("done") { slotEq("confirmed", "true") }
        }

        block()
    }

    // -----------------------------------------------------------------------
    // Regular — should certify
    // -----------------------------------------------------------------------

    @Test
    fun testRegularBookingAgentCertified() {
        val cert = checker.check(bookingContract())
        assertEquals(CertificateStatus.Certified, cert.status)
        assertEquals(MemoryClass.Regular, cert.classification)
        assertTrue(cert.violations.isEmpty(), "Unexpected violations: ${cert.violations}")
    }

    @Test
    fun testRegularStateBoundComputed() {
        val cert = checker.check(bookingContract())
        // nodes=8 (GetDest, GetDate, GetBudget, Search, Confirm, Booked, Exit, Blocked)
        // slots: bool(2) * bool(2) * enum(3) * enum(3) * bool(2) = 72
        // bound = 8 * 72 = 576
        assertNotNull(cert.stateSpaceBound)
        assertEquals(8L * 2 * 2 * 3 * 3 * 2, cert.stateSpaceBound)
    }

    // -----------------------------------------------------------------------
    // Regular — prompt policy violations
    // -----------------------------------------------------------------------

    @Test
    fun testRegularRejectsFullHistoryPromptMode() {
        val contract = bookingContract {
            prompt { mode = PromptMode.FullHistory }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.PROMPT_FULL_HISTORY_FORBIDDEN })
    }

    @Test
    fun testRegularRejectsRawToolResults() {
        val contract = bookingContract {
            prompt { allowRawToolResults = true }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.PROMPT_RAW_TOOL_RESULT_FORBIDDEN })
    }

    @Test
    fun testRegularRejectsHistoryCompression() {
        val contract = bookingContract {
            prompt { allowHistoryCompression = true }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.PROMPT_FULL_HISTORY_FORBIDDEN })
    }

    // -----------------------------------------------------------------------
    // Regular — AgentMemory violations
    // -----------------------------------------------------------------------

    @Test
    fun testRegularRejectsUnrestrictedAgentMemory() {
        val contract = bookingContract {
            agentMemory { mode = AgentMemoryMode.Unrestricted }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.AGENT_MEMORY_UNRESTRICTED_MODE })
    }

    @Test
    fun testRegularRejectsAgentMemoryLoadAll() {
        val contract = bookingContract {
            agentMemory {
                mode = AgentMemoryMode.FiniteFactsOnly
                allowLoadAll = true
            }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.AGENT_MEMORY_LOAD_ALL_FORBIDDEN })
    }

    // -----------------------------------------------------------------------
    // Regular — LongTermMemory violations
    // -----------------------------------------------------------------------

    @Test
    fun testRegularRejectsLongTermMemoryAutoRetrieval() {
        val contract = bookingContract {
            longTermMemory { retrieval = MemoryAccess.Automatic }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.LONG_TERM_MEMORY_AUTO_RETRIEVAL_FORBIDDEN })
    }

    @Test
    fun testRegularRejectsLongTermMemoryAutoIngestion() {
        val contract = bookingContract {
            longTermMemory { ingestion = MemoryAccess.Automatic }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.LONG_TERM_MEMORY_AUTO_INGESTION_FORBIDDEN })
    }

    @Test
    fun testRegularRejectsPromptAugmentationWithoutAbstractor() {
        val contract = bookingContract {
            longTermMemory {
                retrieval = MemoryAccess.ManualOnly
                allowPromptAugmentation = true
                // no retrievedRecordDomain declared
            }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.LONG_TERM_MEMORY_PROMPT_AUGMENTATION_FORBIDDEN })
    }

    // -----------------------------------------------------------------------
    // Regular — Persistence violations
    // -----------------------------------------------------------------------

    @Test
    fun testRegularRejectsFullCheckpointPersistence() {
        val contract = bookingContract {
            persistence { mode = PersistenceMode.FullCheckpointAllowed }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.PERSISTENCE_FULL_CHECKPOINT_FORBIDDEN })
    }

    @Test
    fun testRegularRejectsMessageHistoryInCheckpoint() {
        val contract = bookingContract {
            persistence {
                mode = PersistenceMode.AbstractStateOnly
                allowMessageHistoryInCheckpoint = true
            }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.PERSISTENCE_MESSAGE_HISTORY_FORBIDDEN })
    }

    // -----------------------------------------------------------------------
    // TC classification
    // -----------------------------------------------------------------------

    @Test
    fun testTCClassificationProducesDiagnostic() {
        val contract = formalContract("research-agent") {
            memoryClass = MemoryClass.TC

            slots {
                bool("running")
            }

            prompt { mode = PromptMode.FullHistory }
            persistence { mode = PersistenceMode.FullCheckpointAllowed }
            agentMemory { mode = AgentMemoryMode.Unrestricted }
            longTermMemory {
                retrieval = MemoryAccess.Automatic
                ingestion = MemoryAccess.Automatic
                allowPromptAugmentation = true
            }

            graph {
                initial("Start")
                terminal("Done")
            }
        }

        val cert = checker.check(contract)
        assertEquals(MemoryClass.TC, cert.classification)
        // TC contracts should not be Rejected — they are a valid (if unverifiable) classification
        assertTrue(cert.status != CertificateStatus.Rejected, "TC contract should not be Rejected")
        // Should have informational notes
        assertTrue(cert.violations.isNotEmpty())
        assertNull(cert.stateSpaceBound)
    }

    // -----------------------------------------------------------------------
    // Unknown classification
    // -----------------------------------------------------------------------

    @Test
    fun testUnknownClassificationIsRejected() {
        val contract = formalContract("unknown-agent") {
            memoryClass = MemoryClass.Unknown
            slots { bool("x") }
            graph { initial("Start"); terminal("End") }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Unknown, cert.status)
        assertEquals(MemoryClass.Unknown, cert.classification)
    }

    // -----------------------------------------------------------------------
    // StackScoped checks
    // -----------------------------------------------------------------------

    @Test
    fun testStackScopedWithoutStackContractIsRejected() {
        val contract = formalContract("stack-agent") {
            memoryClass = MemoryClass.StackScoped
            slots { bool("active") }
            graph { initial("Start"); terminal("End") }
            // no stack { } block
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(cert.errors.any { it.code == ContractViolationCode.MISSING_STACK_CONTRACT })
    }

    @Test
    fun testStackScopedWithStackContractCertifies() {
        val contract = formalContract("stack-agent") {
            memoryClass = MemoryClass.StackScoped
            slots { bool("active") }
            prompt {
                mode = PromptMode.ContractOnly
                forbidAllUnbounded()
            }
            persistence { mode = PersistenceMode.Disabled }
            agentMemory { mode = AgentMemoryMode.Disabled }
            longTermMemory { retrieval = MemoryAccess.Disabled; ingestion = MemoryAccess.Disabled }
            stack { frameKind("TaskFrame") }
            graph { initial("Start"); terminal("End") }
        }
        val cert = checker.check(contract)
        assertTrue(cert.isCertified, "Expected certified but got ${cert.status}. Violations: ${cert.violations}")
    }

    // -----------------------------------------------------------------------
    // Repair suggestions
    // -----------------------------------------------------------------------

    @Test
    fun testRepairSuggestionsAreCollected() {
        val contract = bookingContract {
            prompt { mode = PromptMode.FullHistory }
            longTermMemory { retrieval = MemoryAccess.Automatic }
        }
        val cert = checker.check(contract)
        assertTrue(cert.repairSuggestions.isNotEmpty())
    }

    // -----------------------------------------------------------------------
    // Certificate summary
    // -----------------------------------------------------------------------

    @Test
    fun testCertificateSummaryContainsContractId() {
        val cert = checker.check(bookingContract())
        assertTrue(cert.summary().contains("flight-booking"))
        assertTrue(cert.summary().contains("Regular"))
    }

    // -----------------------------------------------------------------------
    // Outcome validation — OUTCOME_UNDECLARED_NODE and OUTCOME_UNDECLARED_SLOT
    // -----------------------------------------------------------------------

    @Test
    fun testOutcomeNextNodeReferencingUndeclaredNodeIsRejected() {
        val contract = bookingContract {
            tools {
                tool("searchFlights", ToolEffect.ReadOnlyExternal) {
                    outcome("underBudget") {
                        nextNode("NONEXISTENT_NODE")
                    }
                }
            }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(
            cert.errors.any { it.code == ContractViolationCode.OUTCOME_UNDECLARED_NODE },
            "Expected OUTCOME_UNDECLARED_NODE violation"
        )
    }

    @Test
    fun testOutcomeSlotUpdateReferencingUndeclaredSlotIsRejected() {
        val contract = bookingContract {
            tools {
                tool("searchFlights", ToolEffect.ReadOnlyExternal) {
                    outcome("underBudget") {
                        update("NO_SUCH_SLOT", "someValue")
                    }
                }
            }
        }
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Rejected, cert.status)
        assertTrue(
            cert.errors.any { it.code == ContractViolationCode.OUTCOME_UNDECLARED_SLOT },
            "Expected OUTCOME_UNDECLARED_SLOT violation"
        )
    }

    @Test
    fun testOutcomeWithValidNextNodeAndSlotUpdateCertifies() {
        val contract = formalContract("concrete-outcomes") {
            memoryClass = MemoryClass.Regular
            slots { enum("quote", listOf("none", "under", "over"), initial = "none") }
            prompt { mode = PromptMode.ContractOnly; forbidAllUnbounded() }
            persistence { mode = PersistenceMode.Disabled }
            agentMemory { mode = AgentMemoryMode.Disabled }
            longTermMemory { retrieval = MemoryAccess.Disabled; ingestion = MemoryAccess.Disabled }
            tools {
                tool("search", ToolEffect.ReadOnlyExternal) {
                    outcome("underBudget") {
                        update("quote", "under")
                        nextNode("Confirm")
                    }
                    outcome("overBudget") {
                        update("quote", "over")
                        nextNode("Exit")
                    }
                }
            }
            graph {
                node("Search"); node("Confirm"); node("Exit")
                initial("Search")
                terminal("Exit")
                edge("Search", "Confirm")
            }
        }
        val cert = checker.check(contract)
        assertTrue(cert.isCertified, "Expected certified. Violations: ${cert.violations}")
    }
}
