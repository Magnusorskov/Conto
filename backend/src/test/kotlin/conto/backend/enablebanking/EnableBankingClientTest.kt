package conto.backend.enablebanking

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.math.BigDecimal
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EnableBankingClientTest {

    private val base = "https://api.example.test"
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
    private val client = EnableBankingClient(builder, base, EnableBankingJwt("app-123", key as RSAPrivateKey))

    @Test
    fun `lists banks and reads snake_case fields`() {
        server.expect(requestTo("$base/aspsps?country=DK"))
            .andExpect(method(HttpMethod.GET))
            .andExpect(header("Authorization", org.hamcrest.Matchers.startsWith("Bearer ey")))
            .andRespond(json("""{"aspsps":[{"name":"Nordea","country":"DK","maximum_consent_validity":15552000,"psu_types":["personal"]}]}"""))

        val banks = client.aspsps("DK")

        assertEquals(listOf(Aspsp("Nordea", "DK", 15552000, listOf("personal"))), banks)
        server.verify()
    }

    @Test
    fun `starts authorization with a snake_case body`() {
        server.expect(requestTo("$base/auth"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.redirect_url").value("https://conto.example/callback"))
            .andExpect(jsonPath("$.psu_type").value("personal"))
            .andExpect(jsonPath("$.aspsp.name").value("Nordea"))
            .andExpect(jsonPath("$.access.valid_until").exists())
            .andRespond(json("""{"url":"https://bank.example/consent","authorization_id":"a1"}"""))

        val response = client.startAuthorization(
            StartAuthorizationRequest(
                access = StartAuthorizationRequest.Access(OffsetDateTime.parse("2027-06-01T00:00:00Z")),
                aspsp = StartAuthorizationRequest.AspspRef("Nordea", "DK"),
                state = "state-1",
                redirectUrl = "https://conto.example/callback",
            )
        )

        assertEquals("https://bank.example/consent", response.url)
        server.verify()
    }

    @Test
    fun `creates a session from the redirect code`() {
        server.expect(requestTo("$base/sessions"))
            .andExpect(jsonPath("$.code").value("code-1"))
            .andRespond(json("""{"session_id":"s1","accounts":[{"uid":"acc-1"},{"uid":"acc-2"}],"aspsp":{"name":"Nordea"}}"""))

        assertEquals(Session("s1", listOf(SessionAccount("acc-1"), SessionAccount("acc-2"))), client.createSession("code-1"))
    }

    @Test
    fun `follows continuation keys and maps transactions`() {
        server.expect(requestTo("$base/accounts/acc-1/transactions?date_from=2025-07-01"))
            .andRespond(json("""{"transactions":[${tx("r1", "DBIT", "105.20")}],"continuation_key":"page 2"}"""))
        server.expect(requestTo("$base/accounts/acc-1/transactions?date_from=2025-07-01&continuation_key=page%202"))
            .andRespond(json("""{"transactions":[${tx("r2", "CRDT", "1000.00")}],"continuation_key":null}"""))

        val transactions = client.allTransactions("acc-1", LocalDate.parse("2025-07-01"))

        assertEquals(listOf("r1", "r2"), transactions.map { it.entryReference })
        val first = transactions.first()
        assertEquals(BigDecimal("-105.20"), first.signedAmount)
        assertEquals("FOETEX FOOD", first.counterpartyName)
        assertEquals(listOf("FOETEX FOOD 74383766336800101222269"), first.remittanceInformation)
        assertEquals(LocalDate.parse("2026-12-03"), first.bookingDate)
        assertEquals("BOOK", first.status)
        assertEquals("r1", first.raw.get("entry_reference").asString())
        assertEquals(BigDecimal("1000.00"), transactions[1].signedAmount)
        server.verify()
    }

    @Test
    fun `retries from the earliest date the bank allows`() {
        server.expect(requestTo("$base/accounts/acc-1/transactions?date_from=2024-12-05"))
            .andRespond(
                withStatus(HttpStatus.UNPROCESSABLE_ENTITY).contentType(MediaType.APPLICATION_JSON).body(
                    """{"code":422,"error":"WRONG_TRANSACTIONS_PERIOD","detail":{"message":"max 540 days","date_from":"2025-06-13"}}"""
                )
            )
        server.expect(requestTo("$base/accounts/acc-1/transactions?date_from=2025-06-14"))
            .andRespond(json("""{"transactions":[${tx("r1", "DBIT", "1.00")}]}"""))

        val transactions = client.allTransactions("acc-1", LocalDate.parse("2024-12-05"))

        assertEquals(1, transactions.size)
        server.verify()
    }

    @Test
    fun `other errors are thrown with status and body`() {
        server.expect(requestTo("$base/aspsps?country=DK"))
            .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("""{"error":"UNAUTHORIZED"}"""))

        val error = assertThrows<EnableBankingException> { client.aspsps("DK") }

        assertEquals(401, error.status)
        assertEquals("""{"error":"UNAUTHORIZED"}""", error.body)
    }

    @Test
    fun `a transaction without reference or counterparty still maps`() {
        server.expect(requestTo("$base/accounts/acc-1/transactions"))
            .andRespond(
                json(
                    """{"transactions":[{"transaction_amount":{"amount":"300.0","currency":"DKK"},
                    "credit_debit_indicator":"DBIT","remittance_information":["opsparing"],"status":"PDNG"}]}"""
                )
            )

        val tx = client.allTransactions("acc-1", null).single()

        assertNull(tx.entryReference)
        assertNull(tx.counterpartyName)
        assertNull(tx.bookingDate)
        assertEquals(listOf("opsparing"), tx.remittanceInformation)
    }

    private fun json(body: String) = withSuccess(body, MediaType.APPLICATION_JSON)

    private fun tx(ref: String, indicator: String, amount: String) = """
        {"entry_reference":"$ref","transaction_amount":{"amount":"$amount","currency":"DKK"},
         "credit_debit_indicator":"$indicator","creditor":{"name":"FOETEX FOOD"},"debtor":null,
         "remittance_information":["FOETEX FOOD 74383766336800101222269"],
         "booking_date":"2026-12-03","value_date":"2026-12-03","status":"BOOK"}
    """.trimIndent()
}
