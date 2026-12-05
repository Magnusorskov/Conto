# Conto — Entity-Relationship Diagram

Two halves:
- **Real money** (built in slice 1): what the bank says. Rows are synced, never edited by hand,
  except `note` and manual cash entries.
- **Virtual money** (planned, slices 3–4): how *we* see it. Every real transaction is assigned to one or
  more splits, each pointing at a virtual account and a category.

Changes from the first draft of this ERD: `AccountGroup` + `VirtualAccount` became one self-referencing
`virtual_account` tree (a group is just a node with children, and limits can sit on any level).
`MerchantAlias` became `categorisation_rule`. `Transaction` is now `account_transaction` (real money)
plus `transaction_split` (where it went in the budget).

```mermaid
erDiagram
    bank_connection ||--o{ account : "currently linked through"
    account ||--o{ account_transaction : has
    account_transaction |o--o| account_transaction : "transfer counterpart"
    account_transaction ||--o{ transaction_split : "split into (planned)"
    virtual_account ||--o{ transaction_split : "planned"
    category ||--o{ transaction_split : "planned"
    virtual_account ||--o{ virtual_account : "parent of (planned)"
    category ||--o{ category : "parent of (planned)"
    virtual_account ||--o{ virtual_transfer : "from / to (planned)"
    categorisation_rule }o--|| category : "suggests (planned)"
    categorisation_rule }o--o| virtual_account : "suggests (planned)"
    account_transaction ||--o{ categorisation_feedback : "corrections (planned)"

    consent_request {
        bigint id PK
        text state UK "random, sent to the bank and back"
        timestamptz valid_until
        timestamptz created_at
        timestamptz completed_at "null until the callback"
    }

    bank_connection {
        bigint id PK
        text provider "enablebanking"
        text external_id "provider session id"
        timestamptz valid_until
    }

    account {
        bigint id PK
        text name
        text kind "CHECKING, SAVINGS, CASH"
        text ownership "JOINT, PERSONAL"
        char currency
        text iban UK "stable identity across consents"
        bigint connection_id FK
        text provider_account_id "changes per consent"
    }

    account_transaction {
        bigint id PK
        bigint account_id FK
        text source "BANK, MANUAL, RECEIPT"
        text external_id "bank reference, unique per account"
        numeric amount "negative = money out"
        char currency
        text counterparty_name
        text counterparty_account "IBAN or account number, if shared"
        text description
        date booking_date
        date value_date
        text status "BOOKED, PENDING"
        text note
        jsonb raw "provider JSON, unchanged"
        boolean internal_transfer "between own accounts"
        bigint transfer_counterpart_id FK "the other half"
    }

    transaction_split {
        bigint id PK
        bigint transaction_id FK
        bigint virtual_account_id FK
        bigint category_id FK
        numeric amount
    }

    virtual_account {
        bigint id PK
        bigint parent_id FK "null = top-level group"
        text name
        numeric monthly_limit
        text color
    }

    category {
        bigint id PK
        bigint parent_id FK "Groceries > Meat"
        text name
    }

    virtual_transfer {
        bigint id PK
        bigint from_virtual_account_id FK
        bigint to_virtual_account_id FK
        numeric amount
        date transfer_date
        text schedule "null = one-off, else e.g. monthly"
    }

    categorisation_rule {
        bigint id PK
        text match_text "after stripping card reference digits"
        bigint category_id FK
        bigint virtual_account_id FK
    }

    categorisation_feedback {
        bigint id PK
        bigint transaction_id FK
        bigint suggested_category_id
        bigint chosen_category_id
        timestamptz created_at
    }
```

Users (Magnus, Katja) and login come with the Android app slice; data is shared by the household,
so most tables won't need a user column.
