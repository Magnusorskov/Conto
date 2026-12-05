package conto.bank.enablebanking

import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue
import java.time.LocalDate

/**
 * HTTP client for the parts of the Enable Banking API that Conto uses.
 * Only [EnableBankingProvider] uses it; everything else goes through [conto.bank.BankDataProvider].
 * Every call gets a fresh JWT from [jwt]. Non-2xx responses throw [EnableBankingException].
 */
internal class EnableBankingClient(
    restClientBuilder: RestClient.Builder,
    baseUrl: String,
    private val jwt: EnableBankingJwt,
) {
    private val restClient = restClientBuilder.baseUrl(baseUrl).build()

    private val mapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        .build()

    fun aspsps(country: String): List<Aspsp> =
        get<AspspList>("/aspsps?country={country}", country).aspsps

    fun startAuthorization(request: StartAuthorizationRequest): StartAuthorizationResponse =
        post("/auth", request)

    fun createSession(code: String): Session = post("/sessions", CreateSessionRequest(code))

    fun accountDetails(accountUid: String): AccountResource = get("/accounts/{uid}/details", accountUid)

    fun transactionsPage(accountUid: String, dateFrom: LocalDate?, continuationKey: String?): TransactionsPage {
        val query = buildList {
            dateFrom?.let { add("date_from=$it") }
            continuationKey?.let { add("continuation_key={key}") }
        }.joinToString("&")
        val uriVars = listOfNotNull(accountUid, continuationKey).toTypedArray()
        return get("/accounts/{uid}/transactions" + if (query.isEmpty()) "" else "?$query", *uriVars)
    }

    /**
     * All transactions from [dateFrom], following continuation keys.
     * If the bank refuses the period (Nordea DK allows 540 days), retries once from the earliest date it accepts.
     */
    fun allTransactions(accountUid: String, dateFrom: LocalDate?): List<JsonNode> {
        var from = dateFrom
        val result = mutableListOf<JsonNode>()
        var continuationKey: String? = null
        var retried = false
        var pages = 0
        do {
            val page = try {
                transactionsPage(accountUid, from, continuationKey)
            } catch (e: EnableBankingException) {
                val earliest = earliestAllowedDate(e)
                if (retried || continuationKey != null || earliest == null) throw e
                retried = true
                from = earliest
                transactionsPage(accountUid, from, null)
            }
            result += page.transactions
            continuationKey = page.continuationKey?.takeIf { it.isNotBlank() }
            pages++
        } while (continuationKey != null && pages < MAX_PAGES)
        return result
    }

    /** Reads `detail.date_from` from a WRONG_TRANSACTIONS_PERIOD error, plus one day of margin. */
    internal fun earliestAllowedDate(e: EnableBankingException): LocalDate? {
        if (e.status != 422) return null
        val body = runCatching { mapper.readTree(e.body) }.getOrNull() ?: return null
        if (body.path("error").asString() != "WRONG_TRANSACTIONS_PERIOD") return null
        val date = body.path("detail").path("date_from").asString()
        return runCatching { LocalDate.parse(date).plusDays(1) }.getOrNull()
    }

    private inline fun <reified T : Any> get(uri: String, vararg uriVars: Any): T =
        mapper.readValue(exchange(restClient.get().uri(uri, *uriVars)))

    private inline fun <reified T : Any> post(uri: String, body: Any): T =
        mapper.readValue(
            exchange(
                restClient.post().uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsString(body))
            )
        )

    private fun exchange(spec: RestClient.RequestHeadersSpec<*>): String =
        spec.header("Authorization", "Bearer ${jwt.create()}")
            .accept(MediaType.APPLICATION_JSON)
            .exchange { _, response ->
                val text = response.body.readAllBytes().toString(Charsets.UTF_8)
                if (!response.statusCode.is2xxSuccessful) throw EnableBankingException(response.statusCode.value(), text)
                text
            }

    private companion object {
        const val MAX_PAGES = 500
    }
}
