package app.paisa.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SenderFilterTest {

    // Test-only header, not a real bank's sender ID. Real IDs come from the user's own SMS.
    private val filter = SenderFilter(
        listOf(Account("acc1", "Test account", AccountKind.BANK, "0001", setOf("TESTBK"))),
    )

    @Test fun extractsHeaderWithAndWithoutSuffix() {
        assertEquals("TESTBK", SenderFilter.dltHeader("AX-TESTBK"))
        assertEquals("TESTBK", SenderFilter.dltHeader("jd-testbk-s"))
        assertEquals("TESTBK", SenderFilter.dltHeader("TESTBK"))
        assertNull(SenderFilter.dltHeader("+919800000000"))
        assertNull(SenderFilter.dltHeader("575758"))
    }

    @Test fun keepsTransactionFromKnownSender() {
        assertEquals(SenderFilter.Verdict.KEEP, filter.check("AX-TESTBK-S", "Rs 100 debited from a/c XX0001"))
    }

    @Test fun dropsUnknownSender() {
        assertEquals(SenderFilter.Verdict.DROP_UNKNOWN_SENDER, filter.check("AX-OTHERS", "Rs 100 debited"))
    }

    @Test fun dropsOtpEvenFromKnownSender() {
        assertEquals(SenderFilter.Verdict.DROP_OTP, filter.check("AX-TESTBK", "123456 is your OTP. Do not share"))
    }

    @Test fun dropsPromotional() {
        assertEquals(SenderFilter.Verdict.DROP_PROMO, filter.check("AX-TESTBK-P", "Get a loan today"))
    }
}
