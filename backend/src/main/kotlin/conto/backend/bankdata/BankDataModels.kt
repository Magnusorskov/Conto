package conto.backend.bankdata

import conto.bank.TransactionStatus
import java.math.BigDecimal
import java.time.LocalDate

enum class AccountKind { CHECKING, SAVINGS, CASH }

enum class Ownership { JOINT, PERSONAL }

enum class TransactionSource { BANK, MANUAL, RECEIPT }

data class Account(
    val id: Long,
    val name: String,
    val kind: AccountKind,
    val ownership: Ownership,
    val currency: String,
    val iban: String?,
    val providerAccountId: String?,
)

data class AccountTransaction(
    val id: Long,
    val accountId: Long,
    val source: TransactionSource,
    val externalId: String?,
    val amount: BigDecimal,
    val currency: String,
    val counterpartyName: String?,
    val description: String,
    val bookingDate: LocalDate?,
    val valueDate: LocalDate?,
    val status: TransactionStatus,
    val note: String?,
)

data class UpsertResult(val inserted: Int, val updated: Int)
