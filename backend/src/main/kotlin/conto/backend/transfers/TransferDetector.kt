package conto.backend.transfers

import conto.backend.bankdata.Account
import conto.backend.bankdata.AccountRepository
import conto.backend.bankdata.AccountTransaction
import conto.backend.bankdata.AccountTransactionRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Finds money moved between the household's own accounts, so it isn't counted as spending or income.
 *
 * 1. **Pairs**: money out of one linked account and the same amount into another linked account, booked
 *    within [TransferProperties.maxDaysApart] days, *and* some evidence that it's a transfer (the bank names
 *    the other account, the text mentions its account number, or the text has a transfer keyword).
 *    Both rows are marked and point at each other.
 * 2. **One-sided**: a row whose counterparty account or text names one of our own accounts, but whose other
 *    half we don't have (e.g. Katja's personal account, which isn't linked). Marked without a counterpart.
 *
 * Amount and date alone are not enough: a 200 kr. refund on one account and a 200 kr. purchase on the other
 * would otherwise become a "transfer". Keywords alone are not enough for one-sided transfers either.
 */
@Service
class TransferDetector(
    private val accounts: AccountRepository,
    private val transactions: AccountTransactionRepository,
    private val properties: TransferProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun detect(since: LocalDate): TransferResult {
        val own = accounts.findAll().mapNotNull { a -> a.iban?.let(::accountNumber)?.let { a.id!! to it } }.toMap()
        val unlinkedOwn = properties.otherOwnAccounts.mapNotNull(::accountNumber)
        val candidates = transactions.findUnpairedBooked(since.minusDays(properties.maxDaysApart))

        val paired = pair(candidates, own)
        var oneSided = 0
        for (tx in candidates) {
            if (tx.transferCounterpart != null || tx.internalTransfer) continue
            val others = own.filterKeys { it != tx.account.id }.values + unlinkedOwn
            if (others.any { tx.mentions(it) }) {
                tx.internalTransfer = true
                oneSided++
            }
        }
        return TransferResult(paired, oneSided).also { log.info("Transfer detection since {}: {}", since, it) }
    }

    private fun pair(candidates: List<AccountTransaction>, own: Map<Long, String>): Int {
        val incoming = candidates.filter { it.amount.signum() > 0 }.toMutableList()
        var pairs = 0
        for (out in candidates.filter { it.amount.signum() < 0 }.sortedWith(compareBy({ it.bookingDate }, { it.id }))) {
            val match = incoming
                .filter { inc ->
                    inc.account.id != out.account.id &&
                        inc.currency == out.currency &&
                        inc.amount.compareTo(out.amount.negate()) == 0 &&
                        daysApart(out, inc) <= properties.maxDaysApart &&
                        looksLikeTransfer(out, inc, own)
                }
                .minWithOrNull(compareBy({ daysApart(out, it) }, { it.id }))
                ?: continue
            incoming.remove(match)
            out.markPairedWith(match)
            match.markPairedWith(out)
            pairs++
        }
        return pairs
    }

    private fun looksLikeTransfer(out: AccountTransaction, inc: AccountTransaction, own: Map<Long, String>): Boolean {
        val outAccount = own[out.account.id]
        val incAccount = own[inc.account.id]
        return (incAccount != null && out.mentions(incAccount)) ||
            (outAccount != null && inc.mentions(outAccount)) ||
            listOf(out, inc).any { tx -> properties.keywords.any { tx.text().contains(it, ignoreCase = true) } }
    }

    private fun AccountTransaction.markPairedWith(other: AccountTransaction) {
        internalTransfer = true
        transferCounterpart = other
    }

    private fun AccountTransaction.text() = listOfNotNull(description, counterpartyName).joinToString(" ")

    /** True if the counterparty account or the text names this account number. */
    private fun AccountTransaction.mentions(accountNumber: String): Boolean =
        counterpartyAccount?.let(::accountNumber) == accountNumber ||
            NUMBER.findAll(text()).any { m ->
                val digits = m.value.filter(Char::isDigit)
                digits.length <= MAX_ACCOUNT_DIGITS && digits.trimStart('0').endsWith(accountNumber)
            }

    private fun daysApart(a: AccountTransaction, b: AccountTransaction) =
        abs(ChronoUnit.DAYS.between(a.bookingDate, b.bookingDate))

    companion object {
        /** Digit runs, allowing spaces and dashes inside: "2000-0123456789", "DK50 2000 0123 4567 89". */
        private val NUMBER = Regex("""\d[\d -]*\d""")

        /** A Danish IBAN has 16 digits; longer runs are card or payment references, not account numbers. */
        private const val MAX_ACCOUNT_DIGITS = 16

        /**
         * The Danish account number (the last 10 digits, without leading zeros) of an IBAN or a
         * "reg-account" number. Null if it is too short to match safely.
         */
        internal fun accountNumber(ibanOrNumber: String): String? =
            ibanOrNumber.filter(Char::isDigit).takeLast(10).trimStart('0').takeIf { it.length >= 6 }
    }
}

data class TransferResult(val paired: Int, val oneSided: Int)

@ConfigurationProperties("conto.transfers")
data class TransferProperties(
    /** Banks may book the two halves on different days (weekends, cut-off times). */
    val maxDaysApart: Long = 3,
    /** Text that marks a transfer when the amounts also match. Matched case-insensitively. */
    val keywords: List<String> = listOf("opsparing", "fra konto", "til konto", "overførsel", "overført"),
    /** IBANs or account numbers of household accounts that aren't linked, e.g. a spouse's personal account. */
    val otherOwnAccounts: List<String> = emptyList(),
)

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TransferProperties::class)
class TransferConfiguration
