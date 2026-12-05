package conto.backend.enablebanking

import conto.backend.bank.BankConnection
import conto.backend.bank.ConsentRequest
import conto.backend.bank.TransactionStatus
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EnableBankingProviderTest {

    private val base = "https://api.example.test"
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
    private val now = Instant.parse("2026-12-05T12:00:00Z")
    private val provider = EnableBankingProvider(
        EnableBankingClient(builder, base, EnableBankingJwt("app-123", key as RSAPrivateKey)),
        Clock.fixed(now, ZoneOffset.UTC),
    )

    @Test
    fun `consent is capped at what the bank allows`() {
        server.expect(requestTo("$base/aspsps?country=DK"))
            .andRespond(json("""{"aspsps":[{"name":"Nordea","country":"DK","maximum_consent_validity":15552000}]}"""))
        server.expect(requestTo("$base/auth"))
            .andExpect(jsonPath("$.access.valid_until").value("2027-06-03T11:59:00Z"))
            .andExpect(jsonPath("$.state").value("state-1"))
            .andRespond(json("""{"url":"https://bank.example/consent"}"""))

        val start = provider.startConsent(consentRequest(validUntil = now.plusSeconds(365L * 86400)))

        assertEquals("https://bank.example/consent", start.url)
        assertEquals(now.plusSeconds(15552000 - 60), start.validUntil)
        server.verify()
    }

    @Test
    fun `a shorter requested consent is kept`() {
        server.expect(requestTo("$base/aspsps?country=DK"))
            .andRespond(json("""{"aspsps":[{"name":"Nordea","country":"DK","maximum_consent_validity":15552000}]}"""))
        server.expect(requestTo("$base/auth")).andRespond(json("""{"url":"u"}"""))

        val requested = now.plusSeconds(10 * 86400)
        assertEquals(requested, provider.startConsent(consentRequest(validUntil = requested)).validUntil)
    }

    @Test
    fun `unknown bank name fails clearly`() {
        server.expect(requestTo("$base/aspsps?country=DK")).andRespond(json("""{"aspsps":[]}"""))

        assertThrows<IllegalArgumentException> { provider.startConsent(consentRequest()) }
    }

    @Test
    fun `completing consent returns the shared accounts`() {
        server.expect(requestTo("$base/sessions"))
            .andRespond(json("""{"session_id":"s1","accounts":[{"uid":"acc-1"},{"uid":"acc-2"}]}"""))

        assertEquals(BankConnection("s1", listOf("acc-1", "acc-2")), provider.completeConsent("code-1"))
    }

    @Test
    fun `fetched transactions are mapped to Conto's terms`() {
        server.expect(requestTo("$base/accounts/acc-1/transactions?date_from=2025-07-01"))
            .andRespond(
                json(
                    """{"transactions":[
                    {"entry_reference":"r1","transaction_amount":{"amount":"105.20","currency":"DKK"},
                     "credit_debit_indicator":"DBIT","creditor":{"name":"FOETEX FOOD"},
                     "remittance_information":["FOETEX FOOD 74383766336800101222269"],
                     "booking_date":"2026-12-03","value_date":"2026-12-04","status":"BOOK"},
                    {"entry_reference":"r2","transaction_amount":{"amount":"1000.0","currency":"DKK"},
                     "credit_debit_indicator":"CRDT","debtor":{"name":"KATJA"},"remittance_information":["Fra Konto"],
                     "booking_date":"2026-11-30","status":"BOOK"}]}"""
                )
            )

        val (card, transfer) = provider.fetchTransactions("acc-1", LocalDate.parse("2025-07-01"))

        assertEquals("r1", card.externalId)
        assertEquals(BigDecimal("-105.20"), card.amount)
        assertEquals("DKK", card.currency)
        assertEquals("FOETEX FOOD", card.counterpartyName)
        assertEquals("FOETEX FOOD 74383766336800101222269", card.description)
        assertEquals(LocalDate.parse("2026-12-03"), card.bookingDate)
        assertEquals(LocalDate.parse("2026-12-04"), card.valueDate)
        assertEquals(TransactionStatus.BOOKED, card.status)
        assertEquals("r1", JsonMapper.builder().build().readTree(card.rawJson).get("entry_reference").asString())

        assertEquals(BigDecimal("1000.0"), transfer.amount)
        assertEquals("KATJA", transfer.counterpartyName)
    }

    @Test
    fun `pending transaction without reference or counterparty still maps`() {
        val node = JsonMapper.builder().build().readTree(
            """{"transaction_amount":{"amount":"300.0","currency":"DKK"},"credit_debit_indicator":"DBIT",
                "remittance_information":["opsparing"],"status":"PDNG"}"""
        )

        val tx = EnableBankingProvider.toFetchedTransaction(node)

        assertNull(tx.externalId)
        assertNull(tx.counterpartyName)
        assertNull(tx.bookingDate)
        assertEquals("opsparing", tx.description)
        assertEquals(TransactionStatus.PENDING, tx.status)
    }

    private fun consentRequest(validUntil: Instant = now.plusSeconds(86400)) =
        ConsentRequest("Nordea", "DK", "state-1", "https://conto.example/callback", validUntil)

    private fun json(body: String) = withSuccess(body, MediaType.APPLICATION_JSON)
}
