-- Transfers between the household's own accounts (salary to joint, joint to savings, ...).
-- They are not spending or income, so budgets and insights must leave them out.

-- The other side's IBAN or account number, when the bank shares it. Strongest hint of an own transfer.
alter table account_transaction add column counterparty_account text;

-- Set by transfer detection (and later corrected by the user), never by sync.
alter table account_transaction add column internal_transfer boolean not null default false;

-- When both accounts are linked, the two halves point at each other. Null for a one-sided transfer
-- (e.g. to a household account we don't fetch) and for everything else.
alter table account_transaction add column transfer_counterpart_id bigint unique
    references account_transaction (id) on delete set null;

alter table account_transaction add constraint transfer_counterpart_implies_transfer
    check (transfer_counterpart_id is null or internal_transfer);
