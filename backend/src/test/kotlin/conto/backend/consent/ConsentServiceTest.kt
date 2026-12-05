package conto.backend.consent

import conto.backend.TestcontainersConfiguration
import conto.backend.bankdata.AccountRepository
import conto.backend.bankdata.AccountTransactionRepository
import conto.backend.bankdata.BankConnectionRepository
import conto.backend.bankdata.Ownership
import conto.backend.sync.AccountSyncResult
import conto.backend.sync.FakeBankDataProvider
import conto.bank.BankConnection
import conto.bank.FetchedTransaction
import conto.bank.LinkedAccount
import conto.bank.TransactionStatus
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpStatus
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@SpringBootTest(properties = ["conto.sync.scheduled=false"])
@Import(TestcontainersConfiguration::class, ConsentServiceTest.Config::class)
class ConsentServiceTest {

    /** A clock the test can move forward, to check the callback timeout. */
    class TestClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    @TestConfiguration
    class Config {
        @Bean fun fakeBankDataProvider() = FakeBankDataProvider()

        @Bean @Primary
        fun testClock() = TestClock(START)
    }

    @Autowired lateinit var consents: ConsentService
    @Autowired lateinit var controller: ConsentController
    @Autowired lateinit var bank: FakeBankDataProvider
    @Autowired lateinit var clock: TestClock
    @Autowired lateinit var requests: ConsentRequestRepository
    @Autowired lateinit var connections: BankConnectionRepository
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var transactions: AccountTransactionRepository

    @BeforeEach
    fun setUp() {
        transactions.deleteAll()
        accounts.deleteAll()
        connections.deleteAll()
        requests.deleteAll()
        bank.reset()
        clock.now = START
    }

    @Test
    fun `start asks the bank for 180 days and remembers the state`() {
        val url = consents.start()

        val sent = bank.consentRequests.single()
        assertEquals("Nordea", sent.bankName)
        assertEquals("DK", sent.country)
        assertEquals(START.plus(Duration.ofDays(180)), sent.validUntil)
        assertEquals("https://bank.example/auth?state=${sent.state}", url)
        assertNotNull(requests.findByState(sent.state))
    }

    @Test
    fun `complete links accounts, guesses ownership and syncs them`() {
        val state = startConsent(code = "code-1")
        bank.transactionsByAccount["uid-joint"] = listOf(transaction("t1"))

        val result = consents.complete(state, "code-1")

        assertEquals(2, result.linkedAccounts)
        assertEquals(2, result.sync.size)
        assertTrue(result.sync.all { it is AccountSyncResult.Synced })

        val joint = accounts.findByIban("DK00 6922")!!
        assertEquals(Ownership.JOINT, joint.ownership)
        assertEquals(Ownership.PERSONAL, accounts.findByIban("DK00 8946")!!.ownership)
        assertEquals(1, transactions.findByAccountIdOrderByBookingDateDescIdDesc(joint.id!!).size)

        val connection = connections.findAll().single()
        assertEquals("fake", connection.provider)
        assertEquals("session-1", connection.externalId)
        assertNotNull(requests.findByState(state)!!.completedAt)
    }

    @Test
    fun `renewing consent moves existing accounts to the new connection instead of duplicating them`() {
        consents.complete(startConsent(code = "code-1", session = "session-1"), "code-1")
        consents.complete(startConsent(code = "code-2", session = "session-2"), "code-2")

        assertEquals(2, accounts.count())
        assertEquals("session-2", accounts.findLinkedWithConnection().map { it.connection!!.externalId }.distinct().single())
    }

    @Test
    fun `unknown state is rejected`() {
        assertThrows<InvalidConsentException> { consents.complete("nope", "code-1") }
    }

    @Test
    fun `a consent can only be completed once`() {
        val state = startConsent(code = "code-1")
        consents.complete(state, "code-1")

        assertThrows<InvalidConsentException> { consents.complete(state, "code-1") }
    }

    @Test
    fun `a callback after the timeout is rejected`() {
        val state = startConsent(code = "code-1")
        clock.now = START.plus(Duration.ofMinutes(31))

        assertThrows<InvalidConsentException> { consents.complete(state, "code-1") }
        assertEquals(0, accounts.count())
    }

    @Test
    fun `callback page reports success`() {
        val state = startConsent(code = "code-1")

        val response = controller.callback(state, "code-1", null, null)

        assertEquals(HttpStatus.OK, response.statusCode)
        assertTrue(response.body!!.contains("2 account(s) linked"))
    }

    @Test
    fun `callback page shows the bank's error, escaped`() {
        val response = controller.callback("s", null, "access_denied", "<script>alert(1)</script>")

        assertEquals(HttpStatus.BAD_REQUEST, response.statusCode)
        assertTrue(response.body!!.contains("&lt;script&gt;"))
        assertTrue("<script>" !in response.body!!)
    }

    @Test
    fun `callback page explains an invalid state`() {
        val response = controller.callback("nope", "code-1", null, null)

        assertEquals(HttpStatus.BAD_REQUEST, response.statusCode)
        assertTrue(response.body!!.contains("Unknown consent"))
    }

    private fun startConsent(code: String, session: String = "session-1"): String {
        bank.connectionsByCode[code] = BankConnection(
            connectionId = session,
            accounts = listOf(
                LinkedAccount("uid-joint", "DK00 6922", "Magnus Example; Katja Example", "DKK"),
                LinkedAccount("uid-magnus", "DK00 8946", "Magnus Example", "DKK"),
            ),
        )
        consents.start()
        return bank.consentRequests.last().state
    }

    private fun transaction(ref: String) = FetchedTransaction(
        externalId = ref,
        amount = BigDecimal("-100.00"),
        currency = "DKK",
        counterpartyName = "Netto",
        description = "Netto",
        bookingDate = LocalDate.of(2026, 12, 1),
        valueDate = LocalDate.of(2026, 12, 1),
        status = TransactionStatus.BOOKED,
        rawJson = "{}",
    )

    companion object {
        val START: Instant = Instant.parse("2026-12-05T12:00:00Z")
    }
}
