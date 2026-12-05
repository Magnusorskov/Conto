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
    val transactionsByAccount = mutableMapOf<String, List<FetchedTransaction>>()
    val failingAccounts = mutableSetOf<String>()
    val fetchCalls = mutableListOf<Pair<String, LocalDate?>>()

    override fun fetchTransactions(accountId: String, since: LocalDate?): List<FetchedTransaction> {
        fetchCalls += accountId to since
        if (accountId in failingAccounts) throw IllegalStateException("bank unavailable")
        return transactionsByAccount[accountId].orEmpty().filter { since == null || it.bookingDate == null || it.bookingDate!! >= since }
    }

    override fun startConsent(request: ConsentRequest): ConsentStart = throw UnsupportedOperationException()

    override fun completeConsent(code: String): BankConnection = throw UnsupportedOperationException()
}
