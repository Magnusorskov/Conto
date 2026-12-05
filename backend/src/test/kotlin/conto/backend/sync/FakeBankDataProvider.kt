package conto.backend.sync

import conto.bank.BankConnection
import conto.bank.BankDataProvider
import conto.bank.ConsentRequest
import conto.bank.ConsentStart
import conto.bank.FetchedTransaction
import java.time.LocalDate

/**
 * In-memory [BankDataProvider] for tests: no HTTP, no Enable Banking.
 * This is what the BankDataProvider interface buys us.
 */
class FakeBankDataProvider : BankDataProvider {
    override val id = "fake"

    val transactionsByAccount = mutableMapOf<String, List<FetchedTransaction>>()
    val failingAccounts = mutableSetOf<String>()
    val fetchCalls = mutableListOf<Pair<String, LocalDate?>>()

    val consentRequests = mutableListOf<ConsentRequest>()
    val connectionsByCode = mutableMapOf<String, BankConnection>()

    override fun fetchTransactions(accountId: String, since: LocalDate?): List<FetchedTransaction> {
        fetchCalls += accountId to since
        if (accountId in failingAccounts) throw IllegalStateException("bank unavailable")
        return transactionsByAccount[accountId].orEmpty().filter { since == null || it.bookingDate == null || it.bookingDate!! >= since }
    }

    override fun startConsent(request: ConsentRequest): ConsentStart {
        consentRequests += request
        return ConsentStart("https://bank.example/auth?state=${request.state}", request.validUntil)
    }

    override fun completeConsent(code: String): BankConnection =
        connectionsByCode[code] ?: throw IllegalArgumentException("unknown code")

    fun reset() {
        transactionsByAccount.clear()
        failingAccounts.clear()
        fetchCalls.clear()
        consentRequests.clear()
        connectionsByCode.clear()
    }
}
