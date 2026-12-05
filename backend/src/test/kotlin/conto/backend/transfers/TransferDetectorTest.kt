package conto.backend.transfers

import conto.backend.TestcontainersConfiguration
import conto.backend.bankdata.Account
import conto.backend.bankdata.AccountKind
import conto.backend.bankdata.AccountRepository
import conto.backend.bankdata.AccountTransaction
import conto.backend.bankdata.AccountTransactionRepository
import conto.backend.bankdata.BankConnection
import conto.backend.bankdata.BankConnectionRepository
import conto.backend.bankdata.BankDataStore
import conto.backend.bankdata.Ownership
import conto.bank.FetchedTransaction
import conto.bank.TransactionStatus
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@SpringBootTest(
    properties = [
        "conto.sync.scheduled=false",
        "conto.transfers.other-own-accounts=DK50 2000 0555666777", // an unlinked household account
    ]
)
@Import(TestcontainersConfiguration::class)
class TransferDetectorTest {

    @Autowired lateinit var detector: TransferDetector
    @Autowired lateinit var store: BankDataStore
    @Autowired lateinit var connections: BankConnectionRepository
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var transactions: AccountTransactionRepository
    @Autowired lateinit var tx: TransactionTemplate

    private lateinit var everyday: Account
    private lateinit var savings: Account
    private lateinit var personal: Account

    @BeforeEach
    fun setUp() {
        transactions.deleteAll()
        accounts.deleteAll()
        connections.deleteAll()
        val connection = connections.save(BankConnection("fake", "session-1", Instant.parse("2027-06-01T00:00:00Z")))
        everyday = account("DK50 2000 0111222333", connection)
        savings = account("DK50 2000 0444555666", connection)
        personal = account("DK50 2000 0777888999", connection)
    }

    @Test
    fun `same amount out and in with a transfer keyword becomes a pair`() {
        val out = save(everyday, "e1", "2026-12-01", "-500.00", "Til Opsparing")
        val inc = save(savings, "s1", "2026-12-02", "500.00", "Fra Konto")

        assertEquals(TransferResult(paired = 1, oneSided = 0), detect())

        assertPaired(out, inc)
    }

    @Test
    fun `an account number in the text is enough evidence`() {
        val out = save(personal, "p1", "2026-12-01", "-3000.00", "Budget 2000-0111222333")
        val inc = save(everyday, "e1", "2026-12-01", "3000.00", "MAGNUS")

        detect()

        assertPaired(out, inc)
    }

    @Test
    fun `the bank's counterparty account is enough evidence`() {
        val out = save(personal, "p1", "2026-12-01", "-3000.00", "Budget", counterpartyAccount = "DK5020000111222333")
        val inc = save(everyday, "e1", "2026-12-01", "3000.00", "MAGNUS")

        detect()

        assertPaired(out, inc)
    }

    @Test
    fun `matching amounts without evidence are left alone`() {
        // A refund on one account and a purchase on the other, same day, same amount.
        val purchase = save(everyday, "e1", "2026-12-01", "-200.00", "MATAS AARHUS")
        val refund = save(personal, "p1", "2026-12-01", "200.00", "ZALANDO REFUND")

        assertEquals(TransferResult(0, 0), detect())

        assertFalse(reload(purchase).internalTransfer)
        assertFalse(reload(refund).internalTransfer)
    }

    @Test
    fun `halves more than three days apart are not paired`() {
        save(everyday, "e1", "2026-12-01", "-500.00", "Til Opsparing")
        save(savings, "s1", "2026-12-05", "500.00", "Fra Konto")

        assertEquals(0, detect().paired)
    }

    @Test
    fun `with two candidates the closest date wins and each row is used once`() {
        val out1 = save(everyday, "e1", "2026-12-01", "-500.00", "Til Opsparing")
        val out2 = save(everyday, "e2", "2026-12-03", "-500.00", "Til Opsparing")
        val inc1 = save(savings, "s1", "2026-12-01", "500.00", "Fra Konto")
        val inc2 = save(savings, "s2", "2026-12-03", "500.00", "Fra Konto")

        assertEquals(2, detect().paired)

        assertPaired(out1, inc1)
        assertPaired(out2, inc2)
    }

    @Test
    fun `naming an unlinked household account makes a one-sided transfer`() {
        val out = save(everyday, "e1", "2026-12-01", "-1000.00", "Til 2000 0555666777")

        assertEquals(TransferResult(0, 1), detect())

        val row = reload(out)
        assertTrue(row.internalTransfer)
        assertNull(row.transferCounterpart)
    }

    @Test
    fun `a keyword alone does not make a one-sided transfer`() {
        val out = save(everyday, "e1", "2026-12-01", "-1000.00", "Overførsel til ven")

        assertEquals(TransferResult(0, 0), detect())
        assertFalse(reload(out).internalTransfer)
    }

    @Test
    fun `long card references containing the digits are not account numbers`() {
        val card = save(everyday, "e1", "2026-12-01", "-89.00", "NETTO 74383766336800444555666")

        detect()

        assertFalse(reload(card).internalTransfer)
    }

    @Test
    fun `running detection again changes nothing`() {
        val out = save(everyday, "e1", "2026-12-01", "-500.00", "Til Opsparing")
        val inc = save(savings, "s1", "2026-12-02", "500.00", "Fra Konto")
        detect()

        assertEquals(TransferResult(0, 0), detect())
        assertPaired(out, inc)
    }

    @Test
    fun `account numbers are the last ten digits without leading zeros`() {
        assertEquals("111222333", TransferDetector.accountNumber("DK50 2000 0111222333"))
        assertEquals("111222333", TransferDetector.accountNumber("2000-0111222333"))
        assertNull(TransferDetector.accountNumber("DK00 0678"))
    }

    private fun detect() = detector.detect(LocalDate.parse("2026-11-01"))

    private fun account(iban: String, connection: BankConnection) =
        store.upsertBankAccount(iban, iban, AccountKind.CHECKING, Ownership.JOINT, "DKK", connection, "uid-$iban")

    private fun save(
        account: Account,
        ref: String,
        date: String,
        amount: String,
        description: String,
        counterpartyAccount: String? = null,
    ): Long {
        store.upsertByReference(
            account,
            listOf(
                FetchedTransaction(
                    externalId = ref,
                    amount = BigDecimal(amount),
                    currency = "DKK",
                    counterpartyName = null,
                    counterpartyAccount = counterpartyAccount,
                    description = description,
                    bookingDate = LocalDate.parse(date),
                    valueDate = LocalDate.parse(date),
                    status = TransactionStatus.BOOKED,
                    rawJson = "{}",
                )
            ),
        )
        return transactions.findByAccountIdAndExternalIdIn(account.id!!, listOf(ref)).single().id!!
    }

    private fun reload(id: Long): AccountTransaction = transactions.findById(id).get()

    private fun assertPaired(a: Long, b: Long) = tx.executeWithoutResult {
        val rowA = reload(a)
        val rowB = reload(b)
        assertTrue(rowA.internalTransfer && rowB.internalTransfer)
        assertEquals(b, rowA.transferCounterpart?.id)
        assertEquals(a, rowB.transferCounterpart?.id)
    }
}
