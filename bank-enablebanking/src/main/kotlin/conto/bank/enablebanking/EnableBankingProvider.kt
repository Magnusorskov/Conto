package conto.bank.enablebanking

import conto.bank.BankConnection
import conto.bank.BankDataProvider
import conto.bank.ConsentRequest
import conto.bank.ConsentStart
import conto.bank.FetchedTransaction
import conto.bank.LinkedAccount
import conto.bank.TransactionStatus
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** [BankDataProvider] backed by Enable Banking. Translates between their API and Conto's bank types. */
internal class EnableBankingProvider(
    private val client: EnableBankingClient,
    private val clock: Clock = Clock.systemUTC(),
) : BankDataProvider {

    override val id = "enablebanking"

    override fun startConsent(request: ConsentRequest): ConsentStart {
        val bank = client.aspsps(request.country).firstOrNull { it.name == request.bankName }
            ?: throw IllegalArgumentException("Enable Banking has no bank named '${request.bankName}' in ${request.country}")

        // Never ask for longer than the bank allows; a minute of margin avoids clock-skew rejections.
        val bankLimit = bank.maximumConsentValidity?.let { clock.instant().plusSeconds(it - 60) }
        val validUntil = listOfNotNull(request.validUntil, bankLimit).min()

        val response = client.startAuthorization(
            StartAuthorizationRequest(
                access = StartAuthorizationRequest.Access(validUntil.atOffset(ZoneOffset.UTC)),
                aspsp = StartAuthorizationRequest.AspspRef(bank.name, bank.country),
                state = request.state,
                redirectUrl = request.redirectUrl,
            )
        )
        return ConsentStart(response.url, validUntil)
    }

    override fun completeConsent(code: String): BankConnection {
        val session = client.createSession(code)
        val accounts = session.accounts.map { account ->
            val uid = requireNotNull(account.uid) { "Enable Banking session ${session.sessionId} has an account without uid" }
            // The session normally includes IBAN, name and currency; ask for details only if it doesn't.
            val full = if (account.accountId?.iban == null) client.accountDetails(uid) else account
            LinkedAccount(
                id = uid,
                iban = requireNotNull(full.accountId?.iban) { "No IBAN for account $uid" },
                name = full.name,
                currency = full.currency ?: "DKK",
            )
        }
        return BankConnection(session.sessionId, accounts)
    }

    override fun fetchTransactions(accountId: String, since: LocalDate?): List<FetchedTransaction> =
        client.allTransactions(accountId, since).map(::toFetchedTransaction)

    companion object {
        internal fun toFetchedTransaction(node: JsonNode): FetchedTransaction {
            val isDebit = node.path("credit_debit_indicator").asString() == "DBIT"
            val amount = BigDecimal(node.path("transaction_amount").path("amount").asString())
            val party = if (isDebit) node.path("creditor") else node.path("debtor")
            val partyAccount = if (isDebit) node.path("creditor_account") else node.path("debtor_account")
            val remittance = node.path("remittance_information")
            return FetchedTransaction(
                externalId = node.textOrNull("entry_reference"),
                amount = if (isDebit) amount.negate() else amount,
                currency = node.path("transaction_amount").path("currency").asString(),
                counterpartyName = party.textOrNull("name"),
                counterpartyAccount = partyAccount.textOrNull("iban") ?: partyAccount.path("other").textOrNull("identification"),
                description = (0 until remittance.size()).joinToString(" ") { remittance.get(it).asString() }.trim(),
                bookingDate = node.textOrNull("booking_date")?.let(LocalDate::parse),
                valueDate = node.textOrNull("value_date")?.let(LocalDate::parse),
                status = if (node.textOrNull("status") == "PDNG") TransactionStatus.PENDING else TransactionStatus.BOOKED,
                rawJson = node.toString(),
            )
        }

        private fun JsonNode.textOrNull(field: String): String? =
            get(field)?.takeIf { it.isString }?.asString()?.takeIf { it.isNotBlank() }
    }
}
