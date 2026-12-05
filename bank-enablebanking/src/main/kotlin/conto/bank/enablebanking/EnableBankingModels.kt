package conto.bank.enablebanking

import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

// Request and response shapes of the Enable Banking API. These stay inside this package:
// the rest of the backend only sees the types in conto.bank.
// JSON is snake_case on the wire; the client's ObjectMapper maps it to camelCase here.

internal data class AspspList(val aspsps: List<Aspsp> = emptyList())

internal data class Aspsp(
    val name: String,
    val country: String,
    /** Longest consent the bank accepts, in seconds (Nordea DK: 180 days). */
    val maximumConsentValidity: Long? = null,
    val psuTypes: List<String> = emptyList(),
)

internal data class StartAuthorizationRequest(
    val access: Access,
    val aspsp: AspspRef,
    val state: String,
    val redirectUrl: String,
    val psuType: String = "personal",
) {
    data class Access(val validUntil: OffsetDateTime)
    data class AspspRef(val name: String, val country: String)
}

internal data class StartAuthorizationResponse(val url: String, val authorizationId: String? = null)

internal data class CreateSessionRequest(val code: String)

internal data class Session(
    val sessionId: String,
    val accounts: List<AccountResource> = emptyList(),
)

/** An account as Enable Banking describes it (in a session, and from GET /accounts/{uid}/details). */
internal data class AccountResource(
    val uid: String? = null,
    val accountId: AccountIdentification? = null,
    val name: String? = null,
    val currency: String? = null,
)

internal data class AccountIdentification(val iban: String? = null)

/** One page from GET /accounts/{uid}/transactions. Transactions stay raw so we can store them unchanged. */
internal data class TransactionsPage(
    val transactions: List<JsonNode> = emptyList(),
    val continuationKey: String? = null,
)

class EnableBankingException(val status: Int, val body: String) :
    RuntimeException("Enable Banking returned HTTP $status: $body")
