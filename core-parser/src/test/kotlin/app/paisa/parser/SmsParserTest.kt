package app.paisa.parser

import app.paisa.parser.Direction.CREDIT
import app.paisa.parser.Direction.DEBIT
import app.paisa.parser.Instrument.ACCOUNT
import app.paisa.parser.Instrument.CREDIT_CARD
import app.paisa.parser.Instrument.DEPOSIT
import app.paisa.parser.Instrument.FASTAG
import app.paisa.parser.Instrument.PREPAID_CARD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Every bank format found in the user's collected SMS (Nov 2026), anonymised: names, account digits,
 * references and amounts are changed, but wording, punctuation and spacing are kept exactly.
 */
class SmsParserTest {

    private val received = LocalDate.of(2026, 11, 29)

    private fun txn(sender: String, body: String): SmsTxn {
        val r = SmsParser.parse(sender, body, received)
        assertTrue("Expected a transaction, got $r for: $body", r is ParseResult.Txn)
        return (r as ParseResult.Txn).txn
    }

    private fun check(
        sender: String, body: String,
        bank: String, instrument: Instrument, last4: String?, date: String, dir: Direction, paise: Long,
        balance: Long? = null, counterparty: String? = null, reference: String? = null, channel: String? = null,
        billPayment: Boolean = false,
    ) {
        val t = txn(sender, body)
        assertEquals("bank", bank, t.bank)
        assertEquals("instrument", instrument, t.instrument)
        assertEquals("last4", last4, t.last4)
        assertEquals("date", LocalDate.parse(date), t.date)
        assertEquals("direction", dir, t.direction)
        assertEquals("amount", paise, t.amountPaise)
        assertEquals("balance", balance, t.balancePaise)
        if (counterparty != null) assertEquals("counterparty", counterparty, t.counterparty)
        if (reference != null) assertEquals("reference", reference, t.reference)
        if (channel != null) assertEquals("channel", channel, t.channel)
        assertEquals("bill payment", billPayment, t.isCardBillPayment)
    }

    // ---------- ICICI ----------

    @Test fun iciciAccountNeftDebit() = check(
        "BT-ICICIT-S",
        "ICICI Bank Acc XX111 debited Rs. 12,000.00 on 01-Oct-26 InfoBIL*NEFT*IN12.Avl Bal Rs. 1,23,456.78.To dispute call 18002662 or SMS BLOCK 111 to 9215676766",
        "ICICI", ACCOUNT, "111", "2026-10-01", DEBIT, 1_200_000, balance = 12_345_678, channel = "NEFT",
    )

    @Test fun iciciAccountUpiDebit() = check(
        "AX-ICICIT-S",
        "ICICI Bank Acct XX111 debited for Rs 2500.00 on 11-Oct-26; RAVI SHARMA credited. UPI:600000000001. Call 18002662 for dispute. SMS BLOCK 111 to 9215676766.",
        "ICICI", ACCOUNT, "111", "2026-10-11", DEBIT, 250_000, counterparty = "RAVI SHARMA", reference = "600000000001", channel = "UPI",
    )

    @Test fun iciciAccountImpsToOwnAccount() = check(
        "BP-ICICIT-S",
        "ICICI Bank Acct XX111 debited with Rs 50,000.00 on 30-Oct-26 &amp; Acct XX222 credited.IMPS:600000000002. Call 18002662 for dispute or SMS BLOCK 111 to 9215676766",
        "ICICI", ACCOUNT, "111", "2026-10-30", DEBIT, 5_000_000, counterparty = "A/c XX222", reference = "600000000002", channel = "IMPS",
    )

    @Test fun iciciAccountNeftCredit() = check(
        "AD-ICICIT-S",
        "ICICI Bank Account XX111 credited:Rs. 1,00,000.00 on 30-Oct-26. Info NEFT-HSBCN00000000001-ACMECO. Available Balance is Rs. 2,00,000.00.",
        "ICICI", ACCOUNT, "111", "2026-10-30", CREDIT, 10_000_000, balance = 20_000_000,
        counterparty = "ACMECO", reference = "HSBCN00000000001", channel = "NEFT",
    )

    @Test fun iciciCardSpendUsing() = check(
        "JX-ICICIT-S",
        "INR 215.00 spent using ICICI Bank Card XX1234 on 04-Oct-26 on ZEPTO MARKETPLA. Avl Limit: INR 7,45,001.44. If not you, call 1800 2662/SMS BLOCK 1234 to 9215676766.",
        "ICICI", CREDIT_CARD, "1234", "2026-10-04", DEBIT, 21_500, counterparty = "ZEPTO MARKETPLA",
    )

    @Test fun iciciCardSpendAt() = check(
        "BG-ICICIT-S",
        "Rs 7,919.00 spent on ICICI Bank Card XX5678 on 21-Oct-26 at AMAZON PAY IN U. Avl Lmt: Rs 6,62,081.00. To dispute, call 18002662/SMS BLOCK 5678 to 9215676766. To convert this txn to EMI give a missed call on 9924667667.",
        "ICICI", CREDIT_CARD, "5678", "2026-10-21", DEBIT, 791_900, counterparty = "AMAZON PAY IN U",
    )

    @Test fun iciciPrepaidDebit() = check(
        "AD-ICICIT-S",
        "Dear Customer, Rs 314.00 debited from ICICI Bank Prepaid Card 9999 on 09-Oct-26. Info- ZEPTO MARKETP. The Available Balance is Rs 14,159.60 . Call 022 50405238 for dispute or SMS BLOCK 9999 to 9215676766.",
        "ICICI", PREPAID_CARD, "9999", "2026-10-09", DEBIT, 31_400, balance = 1_415_960, counterparty = "ZEPTO MARKETP",
    )

    @Test fun iciciCardRefund() = check(
        "BP-ICICIT-S",
        "Orange Health refund of Rs 1,599.00 credited to your ICICI Bank Credit Card XX1234 on 08-NOV-26.",
        "ICICI", CREDIT_CARD, "1234", "2026-11-08", CREDIT, 159_900, counterparty = "Orange Health", channel = "REFUND",
    )

    @Test fun iciciPrepaidLoadUsesReceivedDate() = check(
        "BP-ICICIT-S",
        "Dear Customer, your ICICI Bank Prepaid Card XX9999 is now active and loaded with Rs 8,800.00. The Available Balance is Rs 20,056.43 .",
        "ICICI", PREPAID_CARD, "9999", "2026-11-29", CREDIT, 880_000, balance = 2_005_643,
    )

    @Test fun iciciFastag() = check(
        "BP-ICICIT-S",
        "Rs.60 paid at Hospital Parking Sec 44 Ggn for XX00XX0000 on 28-10-2026 15:03:06 with ICICI Bank FASTag. Bal Rs.270. Call 18002100104 for dispute",
        "ICICI", FASTAG, null, "2026-10-28", DEBIT, 6_000, balance = 27_000, counterparty = "Hospital Parking Sec 44 Ggn",
    )

    // ---------- HDFC ----------

    @Test fun hdfcCardSpend() = check(
        "AD-HDFCBK-S",
        "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 4321 to 7308080808",
        "HDFC", CREDIT_CARD, "4321", "2026-10-04", DEBIT, 37_800, counterparty = "Swiggy",
    )

    @Test fun hdfcCardBillPayment() = check(
        "AD-HDFCBK-S",
        "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 4491.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 4321 ON 14-10-2026.YOUR AVAILABLE LIMIT IS RS. 116838.42",
        "HDFC", CREDIT_CARD, "4321", "2026-10-14", CREDIT, 449_100, billPayment = true,
    )

    @Test fun hdfcCardBillPaymentShortDate() = check(
        "BP-HDFCBK-S",
        "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 6267.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 8765 ON 14-9-2026.YOUR AVAILABLE LIMIT IS RS. 117000.00",
        "HDFC", CREDIT_CARD, "8765", "2026-09-14", CREDIT, 626_700, billPayment = true,
    )

    @Test fun hdfcTwoSmsForOnePaymentShareDedupeKey() {
        val a = txn("VM-HDFCBK-S", "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 6008.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 4321 ON 22-11-2026.YOUR AVAILABLE LIMIT IS RS. 115096.72")
        val b = txn("VM-HDFCBK-S", "HDFC Bank Cardmember, Online Payment of Rs.6008 vide Ref# 00XXXXXXX was credited to your card ending 4321 On 22/NOV/2026_value Date 22/NOV/2026")
        assertEquals(a.dedupeKey(), b.dedupeKey())
        assertEquals("card:4321:2026-11-22:600800", a.dedupeKey())
    }

    @Test fun hdfcNeftDeposit() = check(
        "JM-HDFCBK-S",
        "Update! INR 80,000.00 deposited in HDFC Bank A/c XX3333 on 01-OCT-26 for NEFT Cr-ICIC0SF0002-ASHA VERMA-ASHA VERMA RAVI VERMA-INXXXXXXXXXX0001.Avl bal INR 80,918.29. Cheque deposits in A/C are subject to clearing",
        "HDFC", ACCOUNT, "3333", "2026-10-01", CREDIT, 8_000_000, balance = 8_091_829,
        counterparty = "ASHA VERMA", reference = "INXXXXXXXXXX0001", channel = "NEFT",
    )

    @Test fun hdfcAchDebitEmi() = check(
        "JM-HDFCBK-S",
        "UPDATE: INR 1,08,632.00 debited from HDFC Bank XX3333 on 05-OCT-26. Info: ACH D- HDFC BANK LTD-400000001. Avl bal:INR 7,286.29",
        "HDFC", ACCOUNT, "3333", "2026-10-05", DEBIT, 10_863_200, balance = 728_629,
        counterparty = "HDFC BANK LTD", reference = "400000001", channel = "ACH",
    )

    @Test fun hdfcImpsReceivedMultiline() = check(
        "BP-HDFCBK-S",
        "Received!\nINR 66,981.00 in HDFC Bank A/c xx3333\nOn 04-09-26\nFor IMPS -ASHA VERMA- 600000000003\nAvl bal INR 1,84,952.53",
        "HDFC", ACCOUNT, "3333", "2026-09-04", CREDIT, 6_698_100, balance = 18_495_253,
        counterparty = "ASHA VERMA", reference = "600000000003", channel = "IMPS",
    )

    // ---------- Equitas ----------

    @Test fun equitasUpiCredit() = check(
        "CP-EQUTAS-S",
        "INR 700.00 credited via UPI to Equitas A/c 4444 -Ref:600000000004 on 30-10-26 from MOHIT KUMAR A. Avl Bal is INR 12,242.19.",
        "EQUITAS", ACCOUNT, "4444", "2026-10-30", CREDIT, 70_000, balance = 1_224_219,
        counterparty = "MOHIT KUMAR A", reference = "600000000004", channel = "UPI",
    )

    @Test fun equitasNeftCreditWithoutBalance() = check(
        "CP-EQUTAS-S",
        "INR 55,000.00 credited via NEFT to Equitas A/c 4444 -Ref:ICICN00000000000000001 on 01-11-26 from ASHA VERMA.",
        "EQUITAS", ACCOUNT, "4444", "2026-11-01", CREDIT, 5_500_000, counterparty = "ASHA VERMA", channel = "NEFT",
    )

    @Test fun equitasUpiDebit() = check(
        "CP-EQUTAS-S",
        "INR 70.00 debited from Equitas-4444 via UPI -Ref:600000000005 to HAPPY Shakes on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000",
        "EQUITAS", ACCOUNT, "4444", "2026-10-30", DEBIT, 7_000, balance = 1_152_219,
        counterparty = "HAPPY Shakes", reference = "600000000005", channel = "UPI",
    )

    @Test fun equitasFdInterest() = check(
        "VK-EQUTAS-S",
        "The interest amount INR 895.00 for Term Deposit XXXXXXXX5555/1 is paid on 24-NOV-26.- Equitas Bank",
        "EQUITAS", DEPOSIT, "5555", "2026-11-24", CREDIT, 89_500, channel = "INTEREST",
    )

    // ---------- SBM ----------

    @Test fun sbmUpiCredit() = check(
        "VA-SBMIND-S",
        "Your account XX6666 is credited with INR 10000.00 on 10-05-2026. Info:UPI/P2P/600000000006/200000000.The Curr bal is  83977.05. SBM BANK (INDIA).",
        "SBM", ACCOUNT, "6666", "2026-05-10", CREDIT, 1_000_000, balance = 8_397_705, reference = "600000000006", channel = "UPI",
    )

    @Test fun sbmNeftCredit() = check(
        "AD-SBMIND-S",
        "Your account XX6666 is credited with INR 15000.00 on 01-11-2026. Info:NEFT/IN12000000000001/ASHAVERMA.The Curr bal is  80150.00. SBM BANK (INDIA).",
        "SBM", ACCOUNT, "6666", "2026-11-01", CREDIT, 1_500_000, balance = 8_015_000,
        counterparty = "ASHAVERMA", reference = "IN12000000000001", channel = "NEFT",
    )

    @Test fun sbmInterestCredit() = check(
        "AX-SBMIND-S",
        "Your account XX6666 is credited with INR 150.00 on 01-11-2026. Info:XX6666:Int.Pd:01-10-2026to31-10-2026.The Curr bal is  55150.00. SBM BANK (INDIA).",
        "SBM", ACCOUNT, "6666", "2026-11-01", CREDIT, 15_000, balance = 5_515_000, counterparty = "Interest", channel = "INTEREST",
    )

    @Test fun sbmUpiDebitMultiline() = check(
        "CP-SBMIND-S",
        "Your account XXXXXXXXXX6666 is debited with INR 4000. on 2026-11-08 21:00:25 infor :UPI/P2P/600000000007/RAHUL /BARB0SURA/UPI. The curr bal is INR 76150. If not initiated at your end, click on the given link to raise a dispute\nhttps://retail.sbm.bank.in/x\nSBM BANK (INDIA).",
        "SBM", ACCOUNT, "6666", "2026-11-08", DEBIT, 400_000, balance = 7_615_000,
        counterparty = "RAHUL", reference = "600000000007", channel = "UPI",
    )

    @Test fun sbmDuplicateSmsShareDedupeKey() {
        val body = "Your account XXXXXXXXXX6666 is debited with INR 150. on 2026-11-30 00:04:57 infor :UPI/P2P/600000000008/ASHA VE/ICIC00032/UPI. The curr bal is INR 56000. If not initiated at your end, click on the given link"
        assertEquals(txn("CP-SBMIND-S", body).dedupeKey(), txn("CP-SBMIND-S", body).dedupeKey())
    }

    // ---------- SBI ----------

    @Test fun sbiRtgsSalaryCredit() = check(
        "VM-SBIPSG-S",
        "Dear Customer, INR 9,90,603.00 credited to your A/c No XX7777 on 30/06/2025 through RTGS with UTR HSBCR00000000000000001 by ACME CONSULTING INDIA PRIVATELIMITED:4TH FLOOR BUILDING NO 6 IT/, INFO: /ACC/RTGS /REC/SENDREF:SOFT LOAN-SBI",
        "SBI", ACCOUNT, "7777", "2025-06-30", CREDIT, 99_060_300,
        counterparty = "ACME CONSULTING INDIA PRIVATELIMITED", reference = "HSBCR00000000000000001", channel = "RTGS",
    )

    @Test fun sbiNeftCredit() = check(
        "VK-SBIPSG-S",
        "Dear Customer, INR 5,450.00 credited to your A/c No XX7777 on 28/11/2025 through NEFT with UTR HSBCN00000000001 by ACME CONSULTING INDIA PRIVATE, INFO: BATCHID:0016 /ACC/NEFT//IN-HSBC-054-692405-001 SALARY PAYMENT-SBI",
        "SBI", ACCOUNT, "7777", "2025-11-28", CREDIT, 545_000, counterparty = "ACME CONSULTING INDIA PRIVATE", channel = "NEFT",
    )

    @Test fun sbiImpsDebit() = check(
        "VM-SBIINB-S",
        "Dear Customer, Your a/c no. XXXXXXXX7777 is debited for Rs.1750.00 on 09-09-25 and a/c XXXXXXX888 credited (IMPS Ref no 500000000001).If not done by you, call 1800111109 -SBI",
        "SBI", ACCOUNT, "7777", "2025-09-09", DEBIT, 175_000, counterparty = "A/c XX888", reference = "500000000001", channel = "IMPS",
    )

    // Reported missing on 2026-12-04: SBI sends UPI/transfer credits from a header the parser didn't know,
    // with the amount glued to the account ("X2708-credited") and a ddMMMyy date.
    @Test fun sbiTransferCreditFromNewHeader() = check(
        "JD-SBIUPI-S",
        "Dear SBI User, your A/c X7777-credited by Rs.20000 on 04Dec26 transfer from RAVI  KUMAR Ref No 800000000001 -SBI",
        "SBI", ACCOUNT, "7777", "2026-12-04", CREDIT, 2_000_000, counterparty = "RAVI KUMAR", reference = "800000000001", channel = "TRANSFER",
    )

    @Test fun sbiTransferDebitWithoutPrefix() = check(
        "SBIUPI",
        "Dear SBI User, your A/c X7777-debited by Rs.150.50 on 03Dec26 transfer to TEA STALL Ref No 800000000002 -SBI",
        "SBI", ACCOUNT, "7777", "2026-12-03", DEBIT, 15_050, counterparty = "TEA STALL", reference = "800000000002", channel = "TRANSFER",
    )

    @Test fun unknownBankAccountSmsGoesToReview() {
        val r = SmsParser.parse("AD-NEWBNK-S", "Your A/c XX4321 is credited with Rs 900.00 on 02-12-2026 by NEFT", received)
        assertEquals(ParseResult.Unrecognised, r)
    }

    @Test fun sbiNachDebit() = check(
        "VK-CBSSBI-S",
        "Dear Customer, Your A/C XXXXX947777 has a debit by NACH of Rs 5,000.00 on 15/01/26. Avl Bal Rs 1,10,789.14. Download YONO - SBI",
        "SBI", ACCOUNT, "7777", "2026-01-15", DEBIT, 500_000, balance = 11_078_914, channel = "NACH",
    )

    @Test fun sbiNachDividendCredit() = check(
        "VA-CBSSBI-S",
        "Dear Customer,Your A/C XXXXX947777 has a credit by NACH- CSL FNLDIV 2026 of Rs 22.50 on 27/10/26. Avl Bal Rs 98,727.05. Download YONO-SBI",
        "SBI", ACCOUNT, "7777", "2026-10-27", CREDIT, 2_250, balance = 9_872_705, counterparty = "CSL FNLDIV 2026",
    )

    @Test fun sbiTransferCredit() = check(
        "AD-CBSSBI-S",
        "Your A/C XXXXX947777 Credited INR 5,100.00 on 08/11/26 -Deposit by transfer from Mr. SURESH KUMAR G. Avl Bal INR 1,16,439.55-SBI",
        "SBI", ACCOUNT, "7777", "2026-11-08", CREDIT, 510_000, balance = 11_643_955, counterparty = "Mr. SURESH KUMAR G",
    )

    // ---------- Cards from other issuers ----------

    @Test fun auCardSpend() = check(
        "AX-AUBANK-S",
        "INR 1,271.00 spent at SRIRAM DHABA PRIVATE LI on AU Bank Credit Card x1111 22-09-2026 11:50:06 PM. Not you? Call 180012001500 or SMS PBLOCK 1111 to 5676767",
        "AU", CREDIT_CARD, "1111", "2026-09-22", DEBIT, 127_100, counterparty = "SRIRAM DHABA PRIVATE LI",
    )

    @Test fun auCardPayment() = check(
        "JD-AUBANK-S",
        "Thank you AU Bank Credit Cardholder! Payment of INR 7,847.29 was credited to your Card xx1111 on 21/10/2026. -AU Bank",
        "AU", CREDIT_CARD, "1111", "2026-10-21", CREDIT, 784_729, billPayment = true,
    )

    @Test fun amexSpendLongDate() = check(
        "TX-AMEXIN-S",
        "Alert: You&#39;ve spent INR 304.00 on your AMEX card ** 12222 at DISTRICT EVE on 17 September 2026 at 05:46 PM IST. Call 18004190691 if this was not made by you.",
        "AMEX", CREDIT_CARD, "2222", "2026-09-17", DEBIT, 30_400, counterparty = "DISTRICT EVE",
    )

    @Test fun amexSpendShortFormat() = check(
        "BT-AMEXIN-S",
        "AMEX: A transaction of INR 491.00 was made on your Card ending 2222 at Blinkit on 18-11-2026. Call 18004190691 if this was not made by you.",
        "AMEX", CREDIT_CARD, "2222", "2026-11-18", DEBIT, 49_100, counterparty = "Blinkit",
    )

    @Test fun bobCardUpiSpend() = check(
        "VD-BOBCRD-S",
        "ALERT: INR 284.57 is spent on your BOBCARD ending 3333 at Upi-bikanervala on 13-09-2026. Available credit limit is Rs 332,598.15, Current outstanding is Rs 17,117.28. Not you?  Call 18002090 (toll-free)",
        "BOB", CREDIT_CARD, "3333", "2026-09-13", DEBIT, 28_457, counterparty = "bikanervala", channel = "UPI",
    )

    @Test fun bobCardPayment() = check(
        "VM-BOBCRD-T",
        "Update: Payment of Rs 7793.95 received for your BOBCARD ending 3333 on 2026-11-24. Visit bobcard app for details.",
        "BOB", CREDIT_CARD, "3333", "2026-11-24", CREDIT, 779_395, billPayment = true,
    )

    @Test fun indusindCardPayment() = check(
        "AD-INDUSB-S",
        "Dear Customer, thank you for your Payment of INR 9,376.00 towards your IndusInd Bank Credit Card on 18/10/2026 - IndusInd Bank",
        "INDUSIND", CREDIT_CARD, null, "2026-10-18", CREDIT, 937_600, billPayment = true,
    )

    @Test fun canaraChequeDebit() = check(
        "CP-CANBNK-S",
        "An amount of INR 50,000.00 has been DEBITED from your account XXX999 on 30/08/2025 towards cheque. Total Avail.bal INR 4,358.00. Submission of details of High Value Cheques is mandatory.- Canara Bank",
        "CANARA", ACCOUNT, "999", "2025-08-30", DEBIT, 5_000_000, balance = 435_800, channel = "CHEQUE",
    )

    @Test fun canaraDebit() = check(
        "BT-CANBNK-S",
        "An amount of INR 14,000.00 has been DEBITED to your account XXX999 on 31/08/2025. Total Avail.bal INR 40,058.00.Dial 1930 to report cyber fraud - Canara Bank",
        "CANARA", ACCOUNT, "999", "2025-08-31", DEBIT, 1_400_000, balance = 4_005_800,
    )

    @Test fun axisCashback() = check(
        "VK-AXISBK-S",
        "Congratulations! Cashback of INR 338 has been credited to your Airtel Axis Bank Credit Card XX4444 towards your spends during FEB&#39;26.",
        "AXIS", CREDIT_CARD, "4444", "2026-11-29", CREDIT, 33_800, counterparty = "Cashback",
    )

    // ---------- Not transactions ----------

    private fun assertIgnored(sender: String, body: String) {
        val r = SmsParser.parse(sender, body, received)
        assertTrue("Expected ignored, got $r for: $body", r is ParseResult.Ignored)
    }

    @Test fun ignoresDeclines() {
        assertIgnored("AX-ICICIT-S", "Transaction of Rs 274.00 at Flipkart Internet P has been declined as you have insufficient balance on your ICICI Bank Prepaid Card XX9999 . Avbl Bal: Rs 12,418.53 .")
        assertIgnored("VD-AUBANK-S", "Decline alert on Card xx1111 INR 30,000.00 on 10-11-2026 Reason: txn limit breached")
    }

    @Test fun ignoresStatements() {
        assertIgnored("AD-ICICIT-S", "ICICI Bank Credit Card XX1234 Statement is sent to a****@gmail.com. Total of Rs 15,390.98 or minimum of Rs 770.00 is due by 07-NOV-26.")
        assertIgnored("CP-MYAMEX-S", "Your statement for Amex Card ending 2222 has been generated. Total payment of INR 13,556.14 is due by 08 December 2026.")
    }

    @Test fun ignoresNeftBeneficiaryConfirmation() =
        assertIgnored("JX-ICICIT-S", "ICICI BANK NEFT Transaction with reference number IN12000000000001 for Rs. 15000.00 has been credited to the beneficiary account on 01-11-2026 at 07:02:36")

    @Test fun ignoresSbiMutualFundBillReminders() {
        assertIgnored("AD-SBIINB-S", "Bill of SBI Contra Fund for Rs 5520.0 is generated and shall be auto debited as scheduled. Please maintain sufficient balance in your account.- SBI")
        assertIgnored("AX-SBIINB-S", "SBI Contra Fund bill for Rs 5520.00 is due by <Due_Date>. Please visit SBI UNIPAY portal for bill payment. -SBI")
    }

    @Test fun ignoresMerchantsAndPaymentLinks() {
        assertIgnored("JD-PAYNMO-S", "Dear customer, SCHOOL has requested for INR 31000.00. To initiate the payment process, please click on the outlined payment link.")
        assertIgnored("VM-SWIGGY-S", "Refund of Rs 85 has been initiated for Swiggy order 249844532977334.")
        assertIgnored("AD-AIRBIL-S", "Hi, we have received a payment of Rs. 1262.10 for your Airtel Wi-Fi ID 0000_wifi.")
    }

    @Test fun ignoresInvestmentUpdatesForNow() {
        assertIgnored("AD-SBIMFD-S", "Dear Investor, Purchase - Systematic in Folio 00000000 in Fund : SBI Contra Fund - Direct Growth for date 07-Oct-2026 for amount of INR 5,519.72 at NAV of 396.0702 is processed")
        assertIgnored("AD-NPSCRA-S", "PRAN XX0000: Units for (OCT-2026) contribution of Rs.22866.00 credited with NAV of 03/11/26 -Protean")
        assertIgnored("JD-EPFOHO-S", "Dear XXXXXXXX0000, your passbook balance against XXXXX is Rs. 18,57,880/-. Contribution of Rs. 34,712/- for due month Mar-26 has been received.")
    }

    @Test fun unknownBankFormatIsKeptForReview() {
        val r = SmsParser.parse("AD-HDFCBK-S", "Your HDFC Bank account has something new worth Rs 10 today", received)
        assertEquals(ParseResult.Unrecognised, r)
    }

    @Test fun iciciCardRefundWithRevisedDue() = check(
        "BP-ICICIT-S",
        "DECIFER FINTECH SOLUT refund of Rs 2,065.00 credited to ICICI Bank Credit Card XX6002 on 29-NOV-26. Revised total due Rs 23,751.12, minimum due Rs .00",
        "ICICI", CREDIT_CARD, "6002", "2026-11-29", CREDIT, 206_500, counterparty = "DECIFER FINTECH SOLUT",
    )

    @Test fun iciciCardBbpsPayment() {
        val t = (SmsParser.parse("AX-ICICIT-S", "Payment of Rs 25,816.12 has been received on your ICICI Bank Credit Card XX2009 through Bharat Bill Payment System on 01-DEC-26.", LocalDate.of(2026, 12, 1)) as ParseResult.Txn).txn
        assertEquals("2009", t.last4); assertEquals(CREDIT, t.direction); assertEquals(2_581_612L, t.amountPaise)
        assertEquals(LocalDate.of(2026, 12, 1), t.date); assertEquals(true, t.isCardBillPayment)
    }

    @Test fun amexPaymentReceived() {
        val t = (SmsParser.parse("VA-AMEXIN-S", "Dear Customer, a payment of INR 13,560.00 was received on your Amex Card 1004 on 30/11/2026. It may take 24-48 hours for your payment to be credited. Thank you.", LocalDate.of(2026, 11, 30)) as ParseResult.Txn).txn
        assertEquals("1004", t.last4); assertEquals(CREDIT, t.direction); assertEquals(1_356_000L, t.amountPaise)
        assertEquals(LocalDate.of(2026, 11, 30), t.date); assertEquals(true, t.isCardBillPayment)
    }

    @Test fun cardDueReminderIsIgnored() {
        val r = SmsParser.parse("AX-ICICIT-S", "Pay Total Amount Due of Rs 11,023.00 or Minimum Amount Due of Rs 560.00 by 08-Dec-26 towards ICICI Bank Credit Card XX4008. Delay/Non-payment is reported to Credit Bureaus. Ignore if paid.", LocalDate.of(2026, 12, 1))
        assertTrue(r is ParseResult.Ignored)
    }

    // ---------- Reported 2026-12-07 (anonymised) ----------

    @Test fun indusIndCardSpend() = check(
        "AX-INDUSB-S",
        "INR 1,409.00 spent on IndusInd Card XX1111 on 06-12-2026 09:05:12 pm at FOODPLACE. Avl Lmt: INR 5,98,591.36. To dispute, call 18602677777/SMS BLOCK 1111 to 5676757",
        "INDUSIND", CREDIT_CARD, "1111", "2026-12-06", DEBIT, 140_900, counterparty = "FOODPLACE", channel = "CARD",
    )

    @Test fun iciciCardStandingInstructionProcessed() = check(
        "BP-ICICIT-T",
        "We have successfully processed payment of INR 1799.25 to Merchant Example Software, as per Standing Instruction Abc123XyZ on 06/12/2026 for ICICI Bank Credit Card 1234. To manage your Standing Instructions, visit www.icici.bank.in - Personal - Cards - Manage Standing Instructions. Call 1800 1080 for queries.",
        "ICICI", CREDIT_CARD, "1234", "2026-12-06", DEBIT, 179_925, counterparty = "Example Software", channel = "AUTOPAY",
    )

    @Test fun sbiFundPurchaseIsConfirmationOnly() {
        val t = txn("AX-SBIINB-S", "Transaction of Rs. 5520.00 for SBI Example Fund with reference no. SB000000000000000001 is Successful-SBI")
        assertEquals(552_000L, t.amountPaise)
        assertEquals(received, t.date)
        assertEquals("SBI Example Fund", t.counterparty)
        assertTrue(t.confirmationOnly)
    }

    @Test fun ignoresNoticesThatRepeatACountedPayment() {
        assertIgnored("BP-ICICIT-T", "Payment of INR 1799.25 towards Merchant Example Software to be debited from ICICI Bank Credit Card 1234, as per Standing Instruction Abc123XyZ, is due by 06/12/2026. To cancel this debit or your Standing Instructions, visit www.icici.bank.in - Personal - Cards - Manage Standing Instructions. Call 1800 1080 for queries.")
        assertIgnored("VD-HDFCLI-S", "Dear Customer, We thank you for your payment of INR 40767 towards  policy no. 10000001 and securing your family's financial future. The payment receipt is subject to realisation of funds. You may download the receipt within the next 2-3 working days from https://example.com/r -PY_HDFC Life")
    }
}
