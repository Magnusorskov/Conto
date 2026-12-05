package conto.bank

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * Where bank data comes from, in Conto's own terms.
 *
 * The rest of the backend depends only on this interface. Enable Banking is one implementation
 * (see `conto.bank.enablebanking`); another aggregator, a CSV import or a fake for tests
 * can be swapped in without touching the sync code.
 */
interface BankDataProvider {

    /** Short stable name stored with each connection, e.g. "enablebanking". */
    val id: String

    /** Starts the user's consent at their bank. Send the user to [ConsentStart.url]. */
    fun startConsent(request: ConsentRequest): ConsentStart

    /** Finishes consent with the code the bank sent back to our redirect URL. */
    fun completeConsent(code: String): BankConnection

    /** All transactions on [accountId] from [since], or as far back as the bank allows. */
    fun fetchTransactions(accountId: String, since: LocalDate?): List<FetchedTransaction>
}

data class ConsentRequest(
    val bankName: String,
    val country: String,
    /** Opaque value echoed back on the redirect, to tie the callback to this request. */
    val state: String,
    val redirectUrl: String,
    /** Requested end of access. Providers may shorten it to what the bank allows. */
    val validUntil: Instant,
)

data class ConsentStart(val url: String, val validUntil: Instant)

/** A completed consent: the provider's id for it and the accounts the user shared. */
data class BankConnection(
    val connectionId: String,
    val accounts: List<LinkedAccount>,
)

/** An account the user shared during consent. */
data class LinkedAccount(
    /** The provider's id for the account, used to fetch transactions. Changes with every consent. */
    val id: String,
    /** Stable identity of the account across consents. */
    val iban: String,
    /** The bank's name for the account. Nordea DK uses the holder names, e.g. "KATJA X;MAGNUS Y" for joint. */
    val name: String?,
    val currency: String,
)

data class FetchedTransaction(
    /** The bank's unique reference, used to deduplicate. Pending transactions may have none. */
    val externalId: String?,
    /** Negative for money going out. */
    val amount: BigDecimal,
    val currency: String,
    val counterpartyName: String?,
    /** The other side's account (IBAN or bank account number), when the bank shares it. */
    val counterpartyAccount: String? = null,
    /** Free text as shown in the bank, e.g. "FOETEX FOOD 74383766336800101222269". */
    val description: String,
    val bookingDate: LocalDate?,
    val valueDate: LocalDate?,
    val status: TransactionStatus,
    /** The provider's original JSON for this transaction, stored unchanged. */
    val rawJson: String,
)

enum class TransactionStatus { BOOKED, PENDING }
