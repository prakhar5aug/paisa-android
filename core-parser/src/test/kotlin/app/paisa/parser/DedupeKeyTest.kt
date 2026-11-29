package app.paisa.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDate

class DedupeKeyTest {

    @Test fun cardKeyUsesAgreedFormat() {
        assertEquals("card:1234:2026-11-28:149900", DedupeKey.card("1234", LocalDate.of(2026, 11, 28), 149900))
    }

    @Test fun repeatPurchaseGetsSuffix() {
        assertEquals("card:1234:2026-11-28:149900:2", DedupeKey.card("1234", LocalDate.of(2026, 11, 28), 149900, 2))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadLast4() {
        DedupeKey.card("12a4", LocalDate.of(2026, 11, 28), 100)
    }

    @Test fun bankKeyIgnoresReferenceCaseAndSpaces() {
        assertEquals(DedupeKey.bank("icici", 5000, " abc123 "), DedupeKey.bank("icici", 5000, "ABC123"))
    }

    @Test fun bankKeyChangesWithAmount() {
        assertNotEquals(DedupeKey.bank("icici", 5000, "ABC123"), DedupeKey.bank("icici", 5001, "ABC123"))
    }
}
