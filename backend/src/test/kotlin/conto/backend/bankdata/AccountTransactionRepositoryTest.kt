package conto.backend.bankdata

import conto.backend.TestcontainersConfiguration
import conto.bank.FetchedTransaction
import conto.bank.TransactionStatus
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals

@SpringBootTest
@Import(TestcontainersConfiguration::class)
@Transactional // each test rolls back
class AccountTransactionRepositoryTest {

    @Autowired lateinit var connections: BankConnectionRepository
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var transactions: AccountTransactionRepository
    @Autowired lateinit var jdbc: JdbcClient

    private var accountId = 0L

    @BeforeEach
    fun setUp() {
        val connectionId = connections.insert("enablebanking", "session-1", Instant.parse("2027-06-01T00:00:00Z"))
        accountId = accounts.upsertBankAccount(
            "DK5020001234560678", "Fælles budget", AccountKind.CHECKING, Ownership.JOINT, "DKK", connectionId, "uid-1",
        )
    }

    @Test
    fun `syncing the same transactions twice does not duplicate them`() {
        val batch = listOf(tx("r1", "-105.20"), tx("r2", "1000.00"))

        assertEquals(UpsertResult(inserted = 2, updated = 0), transactions.upsertByReference(accountId, batch))
        assertEquals(UpsertResult(inserted = 0, updated = 2), transactions.upsertByReference(accountId, batch))
        assertEquals(2, transactions.findByAccount(accountId).size)
    }

    @Test
    fun `a pending transaction becomes booked in place and keeps the user's note`() {
        transactions.upsertByReference(accountId, listOf(tx("r1", "-50.00", TransactionStatus.PENDING)))
        jdbc.sql("update account_transaction set note = 'gave Katja cash' where external_id = 'r1'").update()

        transactions.upsertByReference(accountId, listOf(tx("r1", "-52.00", TransactionStatus.BOOKED)))

        val stored = transactions.findByAccount(accountId).single()
        assertEquals(TransactionStatus.BOOKED, stored.status)
        assertEquals(BigDecimal("-52.00"), stored.amount)
        assertEquals("gave Katja cash", stored.note)
    }

    @Test
    fun `pending rows without a reference are replaced on each sync`() {
        transactions.replaceUnreferencedPending(accountId, listOf(tx(null, "-10.00", TransactionStatus.PENDING)))
        transactions.replaceUnreferencedPending(
            accountId,
            listOf(tx(null, "-20.00", TransactionStatus.PENDING), tx(null, "-30.00", TransactionStatus.PENDING)),
        )

        assertEquals(
            listOf(BigDecimal("-30.00"), BigDecimal("-20.00")),
            transactions.findByAccount(accountId).map { it.amount }.sorted(),
        )
    }

    @Test
    fun `the raw provider JSON is stored as jsonb`() {
        transactions.upsertByReference(accountId, listOf(tx("r1", "-1.00")))

        val reference = jdbc.sql("select raw ->> 'entry_reference' from account_transaction").query(String::class.java).single()
        assertEquals("r1", reference)
    }

    @Test
    fun `a new consent updates the provider id of a known account instead of creating a new one`() {
        val newConnection = connections.insert("enablebanking", "session-2", Instant.parse("2027-12-01T00:00:00Z"))

        val sameId = accounts.upsertBankAccount(
            "DK5020001234560678", "ignored", AccountKind.CHECKING, Ownership.JOINT, "DKK", newConnection, "uid-2",
        )

        assertEquals(accountId, sameId)
        val account = accounts.findAll().single()
        assertEquals("uid-2", account.providerAccountId)
        assertEquals("Fælles budget", account.name)
    }

    @Test
    fun `manual rows can't pretend to come from the bank`() {
        assertThrows<DataIntegrityViolationException> {
            jdbc.sql(
                """insert into account_transaction (account_id, source, amount, currency, description, status)
                   values (:id, 'BANK', -1, 'DKK', 'no raw json', 'BOOKED')"""
            ).param("id", accountId).update()
        }
    }

    private fun tx(ref: String?, amount: String, status: TransactionStatus = TransactionStatus.BOOKED) = FetchedTransaction(
        externalId = ref,
        amount = BigDecimal(amount),
        currency = "DKK",
        counterpartyName = "FOETEX FOOD",
        description = "FOETEX FOOD 74383766336800101222269",
        bookingDate = LocalDate.parse("2026-12-03"),
        valueDate = LocalDate.parse("2026-12-03"),
        status = status,
        rawJson = """{"entry_reference": ${ref?.let { "\"$it\"" } ?: "null"}}""",
    )
}
