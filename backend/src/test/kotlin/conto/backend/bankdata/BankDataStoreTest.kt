package conto.backend.bankdata

import conto.backend.TestcontainersConfiguration
import conto.bank.FetchedTransaction
import conto.bank.TransactionStatus
import jakarta.persistence.EntityManager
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
class BankDataStoreTest {

    @Autowired lateinit var store: BankDataStore
    @Autowired lateinit var connections: BankConnectionRepository
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var transactions: AccountTransactionRepository
    @Autowired lateinit var entityManager: EntityManager
    @Autowired lateinit var jdbc: JdbcClient

    private lateinit var account: Account

    @BeforeEach
    fun setUp() {
        val connection = connections.save(BankConnection("enablebanking", "session-1", Instant.parse("2027-06-01T00:00:00Z")))
        account = store.upsertBankAccount(
            "DK5020001234560678", "Fælles budget", AccountKind.CHECKING, Ownership.JOINT, "DKK", connection, "uid-1",
        )
    }

    @Test
    fun `syncing the same transactions twice does not duplicate them`() {
        val batch = listOf(tx("r1", "-105.20"), tx("r2", "1000.00"))

        assertEquals(UpsertResult(inserted = 2, updated = 0), store.upsertByReference(account, batch))
        flushAndClear()
        assertEquals(UpsertResult(inserted = 0, updated = 2), store.upsertByReference(account, batch))
        flushAndClear()
        assertEquals(2, stored().size)
    }

    @Test
    fun `a pending transaction becomes booked in place and keeps the user's note`() {
        store.upsertByReference(account, listOf(tx("r1", "-50.00", TransactionStatus.PENDING)))
        stored().single().note = "gave Katja cash"
        flushAndClear()

        store.upsertByReference(account, listOf(tx("r1", "-52.00", TransactionStatus.BOOKED)))
        flushAndClear()

        val row = stored().single()
        assertEquals(TransactionStatus.BOOKED, row.status)
        assertEquals(BigDecimal("-52.00"), row.amount)
        assertEquals("gave Katja cash", row.note)
    }

    @Test
    fun `pending rows without a reference are replaced on each sync`() {
        store.replaceUnreferencedPending(account, listOf(tx(null, "-10.00", TransactionStatus.PENDING)))
        flushAndClear()
        store.replaceUnreferencedPending(
            account,
            listOf(tx(null, "-20.00", TransactionStatus.PENDING), tx(null, "-30.00", TransactionStatus.PENDING)),
        )
        flushAndClear()

        assertEquals(listOf(BigDecimal("-30.00"), BigDecimal("-20.00")), stored().map { it.amount }.sorted())
    }

    @Test
    fun `the raw provider JSON is stored as jsonb`() {
        store.upsertByReference(account, listOf(tx("r1", "-1.00")))
        flushAndClear()

        val reference = jdbc.sql("select raw ->> 'entry_reference' from account_transaction").query(String::class.java).single()
        assertEquals("r1", reference)
    }

    @Test
    fun `a new consent updates the provider id of a known account instead of creating a new one`() {
        val newConnection = connections.save(BankConnection("enablebanking", "session-2", Instant.parse("2027-12-01T00:00:00Z")))

        val same = store.upsertBankAccount(
            "DK5020001234560678", "ignored", AccountKind.CHECKING, Ownership.JOINT, "DKK", newConnection, "uid-2",
        )
        flushAndClear()

        assertEquals(account.id, same.id)
        val reloaded = accounts.findAll().single()
        assertEquals("uid-2", reloaded.providerAccountId)
        assertEquals("Fælles budget", reloaded.name)
    }

    @Test
    fun `bank rows must carry raw JSON`() {
        flushAndClear()
        assertThrows<DataIntegrityViolationException> {
            jdbc.sql(
                """insert into account_transaction (account_id, source, amount, currency, description, status)
                   values (:id, 'BANK', -1, 'DKK', 'no raw json', 'BOOKED')"""
            ).param("id", account.id).update()
        }
    }

    private fun stored() = transactions.findByAccountIdOrderByBookingDateDescIdDesc(account.id!!)

    private fun flushAndClear() {
        entityManager.flush()
        entityManager.clear()
        account = accounts.findById(account.id!!).orElseThrow()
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
