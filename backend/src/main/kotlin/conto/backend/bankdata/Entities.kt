package conto.backend.bankdata

import conto.bank.TransactionStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToOne
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

// Entities are plain classes, not data classes: JPA identity is the database id, and data-class
// equals/hashCode over mutable fields and lazy relations causes subtle bugs with Hibernate.
// The schema itself is defined by Flyway (db/migration); Hibernate validates against it on startup.

enum class AccountKind { CHECKING, SAVINGS, CASH }

enum class Ownership { JOINT, PERSONAL }

enum class TransactionSource { BANK, MANUAL, RECEIPT }

/** One consent at a bank through a provider (an Enable Banking session). */
@Entity
@Table(name = "bank_connection")
class BankConnection(
    @Column(nullable = false)
    var provider: String,

    @Column(name = "external_id", nullable = false)
    var externalId: String,

    @Column(name = "valid_until", nullable = false)
    var validUntil: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    var createdAt: Instant? = null
}

/** A real money container: a bank account, or "Cash" for manual entries. */
@Entity
@Table(name = "account")
class Account(
    @Column(nullable = false)
    var name: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var kind: AccountKind,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var ownership: Ownership,

    @Column(nullable = false)
    var currency: String = "DKK",

    /** Stable identity of a bank account across consents. Null for cash. */
    @Column(unique = true)
    var iban: String? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "connection_id")
    var connection: BankConnection? = null,

    /** The provider's id for this account; changes with every new consent. */
    @Column(name = "provider_account_id")
    var providerAccountId: String? = null,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    var createdAt: Instant? = null
}

/** A money movement on a real account, from the bank or entered by hand. */
@Entity
@Table(name = "account_transaction")
class AccountTransaction(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    var account: Account,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var source: TransactionSource,

    /** Bank reference; unique per account when present. */
    @Column(name = "external_id")
    var externalId: String?,

    /** Negative = money out. */
    @Column(nullable = false, precision = 14, scale = 2)
    var amount: BigDecimal,

    @Column(nullable = false)
    var currency: String,

    @Column(name = "counterparty_name")
    var counterpartyName: String?,

    /** The other side's IBAN or account number, when the bank shares it. */
    @Column(name = "counterparty_account")
    var counterpartyAccount: String? = null,

    @Column(nullable = false)
    var description: String,

    @Column(name = "booking_date")
    var bookingDate: LocalDate?,

    @Column(name = "value_date")
    var valueDate: LocalDate?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: TransactionStatus,

    /** Provider JSON, unchanged. Only bank rows have it. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    var raw: String?,

    /** The user's own note, set in the app. Never overwritten by sync. */
    var note: String? = null,
) {
    /**
     * Money moved between the household's own accounts: not spending or income, so budgets and
     * insights leave it out. Set by [conto.backend.transfers.TransferDetector], never by sync.
     */
    @Column(name = "internal_transfer", nullable = false)
    var internalTransfer: Boolean = false

    /** The other half of an internal transfer, when both accounts are linked. Both rows point at each other. */
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "transfer_counterpart_id")
    var transferCounterpart: AccountTransaction? = null

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now()

    @PreUpdate
    fun touch() {
        updatedAt = Instant.now()
    }
}
