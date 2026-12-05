package conto.backend.sync

import conto.backend.TestcontainersConfiguration
import conto.backend.bankdata.Account
import conto.backend.bankdata.AccountKind
import conto.backend.bankdata.AccountRepository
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
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@SpringBootTest(properties = ["conto.sync.scheduled=false"])
@Import(TestcontainersConfiguration::class, BankSyncServiceTest.Config::class)
class BankSyncServiceTest {

    @TestConfiguration
    class Config {
        @Bean fun fakeBankDataProvider() = FakeBankDataProvider()

        @Bean @Primary
        fun fixedClock(): Clock = Clock.fixed(Instant.parse("2026-12-05T12:00:00Z"), ZoneOffset.UTC)
    }

    @Autowired lateinit var sync: BankSyncService
    @Autowired lateinit var bank: FakeBankDataProvider
    @Autowired lateinit var connections: BankConnectionRepository
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var transactions: AccountTransactionRepository
    @Autowired lateinit var store: BankDataStore

    private lateinit var everyday: Account

    @BeforeEach
    fun setUp() {
        transactions.deleteAll()
        accounts.deleteAll()
        connections.deleteAll()
        bank.transactionsByAccount.clear()
        bank.failingAccounts.clear()
        bank.fetchCalls.clear()
        everyday = linkAccount("DK00 0678", "uid-everyday", validUntil = "2027-06-01T00:00:00Z")
    }

    @Test
    fun `first sync asks for two years and stores everything`() {
        bank.transactionsByAccount["uid-everyday"] = listOf(tx("r1", "2026-12-03", "-105.20"), tx("r2", "2026-11-30", "1000.00"))

        val result = sync.syncAll().single()

        assertEquals("uid-everyday" to LocalDate.parse("2024-12-05"), bank.fetchCalls.single())
        assertIs<AccountSyncResult.Synced>(result)
        assertEquals(2, result.inserted)
        assertEquals(2, stored().size)
    }

    @Test
    fun `later syncs overlap ten days and never duplicate`() {
        bank.transactionsByAccount["uid-everyday"] = listOf(tx("r1", "2026-12-03", "-105.20"))
        sync.syncAll()

        bank.transactionsByAccount["uid-everyday"] = listOf(tx("r1", "2026-12-03", "-105.20"), tx("r2", "2026-12-04", "-20.00"))
        val result = sync.syncAll().single() as AccountSyncResult.Synced

        assertEquals(LocalDate.parse("2026-11-23"), result.since)
        assertEquals(1, result.inserted)
        assertEquals(1, result.updated)
        assertEquals(2, stored().size)
    }

    @Test
    fun `pending becomes booked on the next sync`() {
        bank.transactionsByAccount["uid-everyday"] = listOf(tx("r1", "2026-12-04", "-50.00", TransactionStatus.PENDING))
        sync.syncAll()
        bank.transactionsByAccount["uid-everyday"] = listOf(tx("r1", "2026-12-04", "-52.00"))
        sync.syncAll()

        val row = stored().single()
        assertEquals(TransactionStatus.BOOKED, row.status)
        assertEquals(BigDecimal("-52.00"), row.amount)
    }

    @Test
    fun `booked transactions without a reference get stable fallback keys`() {
        val coffee = tx(null, "2026-12-04", "-35.00")
        bank.transactionsByAccount["uid-everyday"] = listOf(coffee, coffee) // two identical coffees the same day
        sync.syncAll()
        sync.syncAll()

        val rows = stored()
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.externalId!!.startsWith("conto:") })
        assertEquals(2, rows.map { it.externalId }.toSet().size)
    }

    @Test
    fun `pending transactions without a reference are replaced, not piled up`() {
        bank.transactionsByAccount["uid-everyday"] = listOf(tx(null, "2026-12-05", "-10.00", TransactionStatus.PENDING))
        sync.syncAll()
        bank.transactionsByAccount["uid-everyday"] = listOf(tx(null, "2026-12-05", "-12.00", TransactionStatus.PENDING))
        sync.syncAll()

        assertEquals(listOf(BigDecimal("-12.00")), stored().map { it.amount })
    }

    @Test
    fun `expired consent is skipped without calling the bank`() {
        linkAccount("DK00 6922", "uid-old", validUntil = "2026-12-01T00:00:00Z")

        val results = sync.syncAll()

        assertTrue(results.any { it is AccountSyncResult.ConsentExpired })
        assertEquals(listOf("uid-everyday"), bank.fetchCalls.map { it.first })
    }

    @Test
    fun `one failing account does not stop the others`() {
        linkAccount("DK00 8946", "uid-personal", validUntil = "2027-06-01T00:00:00Z")
        bank.failingAccounts += "uid-everyday"
        bank.transactionsByAccount["uid-personal"] = listOf(tx("p1", "2026-12-04", "-79.20"))

        val results = sync.syncAll()

        assertEquals(1, results.count { it is AccountSyncResult.Failed })
        assertEquals(1, results.count { it is AccountSyncResult.Synced })
    }

    @Test
    fun `transfers between linked accounts are detected after syncing`() {
        val savings = linkAccount("DK50 2000 0444555666", "uid-savings", validUntil = "2027-06-01T00:00:00Z")
        bank.transactionsByAccount["uid-everyday"] = listOf(tx("e1", "2026-12-01", "-500.00").copy(description = "Til Opsparing"))
        bank.transactionsByAccount["uid-savings"] = listOf(tx("s1", "2026-12-02", "500.00").copy(description = "Fra Konto"))

        sync.syncAll()

        assertTrue(stored().single().internalTransfer)
        assertTrue(transactions.findByAccountIdOrderByBookingDateDescIdDesc(savings.id!!).single().internalTransfer)
    }

    private fun linkAccount(iban: String, providerId: String, validUntil: String): Account {
        val connection = connections.save(BankConnection("fake", "session-$providerId", Instant.parse(validUntil)))
        return store.upsertBankAccount(iban, iban, AccountKind.CHECKING, Ownership.JOINT, "DKK", connection, providerId)
    }

    private fun stored() = transactions.findByAccountIdOrderByBookingDateDescIdDesc(everyday.id!!)

    private fun tx(ref: String?, date: String, amount: String, status: TransactionStatus = TransactionStatus.BOOKED) =
        FetchedTransaction(
            externalId = ref,
            amount = BigDecimal(amount),
            currency = "DKK",
            counterpartyName = null,
            description = "MENY HORNSLET",
            bookingDate = LocalDate.parse(date),
            valueDate = LocalDate.parse(date),
            status = status,
            rawJson = "{}",
        )
}
