package formalcontracts

import formalcontracts.model.BoolDomain
import formalcontracts.model.BoolValue
import formalcontracts.model.EnumDomain
import formalcontracts.model.FormalSlot
import formalcontracts.model.FiniteSymbolDomain
import formalcontracts.model.IntRangeDomain
import formalcontracts.model.IntValue
import formalcontracts.model.SymbolValue
import formalcontracts.model.UnboundedStringDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FormalDomainTest {

    @Test
    fun testBoolDomainSize() {
        assertEquals(2L, BoolDomain.size)
        assertTrue(BoolDomain.isFinite)
    }

    @Test
    fun testEnumDomainSize() {
        val domain = EnumDomain(listOf("missing", "under", "over"))
        assertEquals(3L, domain.size)
        assertTrue(domain.isFinite)
    }

    @Test
    fun testEnumDomainRejectsDuplicates() {
        assertFailsWith<IllegalArgumentException> {
            EnumDomain(listOf("a", "a", "b"))
        }
    }

    @Test
    fun testEnumDomainRejectsEmpty() {
        assertFailsWith<IllegalArgumentException> {
            EnumDomain(emptyList())
        }
    }

    @Test
    fun testFiniteSymbolDomainSize() {
        val domain = FiniteSymbolDomain(setOf("x", "y", "z"))
        assertEquals(3L, domain.size)
        assertTrue(domain.isFinite)
    }

    @Test
    fun testIntRangeDomainSize() {
        val domain = IntRangeDomain(0, 7)
        assertEquals(8L, domain.size)
        assertTrue(domain.isFinite)
    }

    @Test
    fun testIntRangeDomainSingleValue() {
        val domain = IntRangeDomain(5, 5)
        assertEquals(1L, domain.size)
    }

    @Test
    fun testIntRangeDomainRejectsInvalidRange() {
        assertFailsWith<IllegalArgumentException> {
            IntRangeDomain(max = 2, min = 5)
        }
    }

    @Test
    fun testUnboundedStringDomainIsInfinite() {
        assertNull(UnboundedStringDomain.size)
        assertFalse(UnboundedStringDomain.isFinite)
    }

    @Test
    fun testFormalSlotRejectsBoolValueForEnumDomain() {
        assertFailsWith<IllegalStateException> {
            FormalSlot("x", EnumDomain(listOf("a", "b")), BoolValue(true))
        }
    }

    @Test
    fun testFormalSlotRejectsSymbolNotInEnumDomain() {
        assertFailsWith<IllegalStateException> {
            FormalSlot("x", EnumDomain(listOf("a", "b")), SymbolValue("c"))
        }
    }

    @Test
    fun testFormalSlotRejectsIntOutOfRange() {
        assertFailsWith<IllegalStateException> {
            FormalSlot("x", IntRangeDomain(0, 5), IntValue(10))
        }
    }

    @Test
    fun testFormalSlotAcceptsValidInitial() {
        val slot = FormalSlot("dest", BoolDomain, BoolValue(false))
        assertEquals("dest", slot.name)
        assertEquals(BoolValue(false), slot.initial)
    }

    @Test
    fun testFormalSlotNoInitial() {
        val slot = FormalSlot("phase", EnumDomain(listOf("GetDest", "Search", "Booked")))
        assertNull(slot.initial)
    }
}
