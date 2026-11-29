package app.paisa.parser

import app.paisa.parser.MoneySmsDetector.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Test strings are written for the detector's rules, not copied from any bank. Real bank formats are
 * tested in the per-bank template tests once the user's own SMS are collected.
 */
class MoneySmsDetectorTest {

    @Test fun keepsDebitFromCommercialSender() {
        assertEquals(Verdict.KEEP, MoneySmsDetector.check("AX-ABCDEF-S", "Rs.1,250.00 debited from a/c XX0001 on 28-11-26"))
    }

    @Test fun keepsRupeeSymbolAndInr() {
        assertEquals(Verdict.KEEP, MoneySmsDetector.check("VM-ABCDEF", "₹499 spent on card XX0002"))
        assertEquals(Verdict.KEEP, MoneySmsDetector.check("VM-ABCDEF-T", "INR 20000 credited to your account"))
    }

    @Test fun rejectsPhoneNumberSender() {
        assertEquals(Verdict.NOT_COMMERCIAL_SENDER, MoneySmsDetector.check("+919800000000", "Sent you Rs 500"))
    }

    @Test fun rejectsPromotional() {
        assertEquals(Verdict.PROMO, MoneySmsDetector.check("AX-ABCDEF-P", "Get Rs 500 cashback when you pay"))
    }

    @Test fun rejectsOtpEvenWithAmount() {
        assertEquals(Verdict.OTP, MoneySmsDetector.check("AX-ABCDEF", "OTP 123456 for txn of Rs 999. Do not share"))
    }

    @Test fun rejectsNonTransaction() {
        assertEquals(Verdict.NOT_A_TRANSACTION, MoneySmsDetector.check("AX-ABCDEF", "Your statement is ready to view"))
        assertEquals(Verdict.NOT_A_TRANSACTION, MoneySmsDetector.check("AX-ABCDEF", "Payment received, thank you"))
    }
}
