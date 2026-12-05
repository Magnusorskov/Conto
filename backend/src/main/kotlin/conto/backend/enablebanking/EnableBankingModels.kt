package conto.backend.enablebanking

import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

// Request and response shapes of the Enable Banking API that Conto uses.
// JSON is snake_case on the wire; the client's ObjectMapper maps it to camelCase here.

data class AspspList(val aspsps: List<Aspsp> = emptyList())

data class Aspsp(
    val name: String,
    val country: String,
    /** Longest consent the bank accepts, in seconds (Nordea DK: 180 days). */
    val maximumConsentValidity: Long? = null,
    val psuTypes: List<String> = emptyList(),
)

data class StartAuthorizationRequest(
    val access: Access,
    val aspsp: AspspRef,
    val state: String,
    val redirectUrl: String,
    val psuType: String = "personal",
) {
    data class Access(val validUntil: OffsetDateTime)
    data class AspspRef(val name: String, val country: String)
}

data class StartAuthorizationResponse(val url: String, val authorizationId: String? = null)

data class CreateSessionRequest(val code: String)

data class Session(
    val sessionId: String,
    val accounts: List<SessionAccount> = emptyList(),
)

data class SessionAccount(val uid: String)

/** One page from GET /accounts/{uid}/transactions. Transactions stay raw so we can store them unchanged. */
data class TransactionsPage(
    val transactions: List<JsonNode> = emptyList(),
    val continuationKey: String? = null,
)

/** The fields Conto reads from a transaction. The full JSON is kept in [raw]. */
data class BankTransaction(
    val entryReference: String?,
    val amount: BigDecimal,
    val currency: String,
    val isDebit: Boolean,
    val counterpartyName: String?,
    val remittanceInformation: List<String>,
    val bookingDate: LocalDate?,
    val valueDate: LocalDate?,
    val status: String?,
    val raw: JsonNode,
) {
    /** Signed amount: negative for money going out. */
    val signedAmount: BigDecimal get() = if (isDebit) amount.negate() else amount

    companion object {
        fun from(node: JsonNode): BankTransaction {
            val isDebit = node.path("credit_debit_indicator").asString() == "DBIT"
            val party = if (isDebit) node.path("creditor") else node.path("debtor")
            return BankTransaction(
                entryReference = node.textOrNull("entry_reference"),
                amount = BigDecimal(node.path("transaction_amount").path("amount").asString()),
                currency = node.path("transaction_amount").path("currency").asString(),
                isDebit = isDebit,
                counterpartyName = party.textOrNull("name"),
                remittanceInformation = node.path("remittance_information").let { lines -> (0 until lines.size()).map { lines.get(it).asString() } },
                bookingDate = node.textOrNull("booking_date")?.let(LocalDate::parse),
                valueDate = node.textOrNull("value_date")?.let(LocalDate::parse),
                status = node.textOrNull("status"),
                raw = node,
            )
        }

        private fun JsonNode.textOrNull(field: String): String? =
            get(field)?.takeIf { it.isString }?.asString()?.takeIf { it.isNotBlank() }
    }
}

class EnableBankingException(val status: Int, val body: String) :
    RuntimeException("Enable Banking returned HTTP $status: $body")
