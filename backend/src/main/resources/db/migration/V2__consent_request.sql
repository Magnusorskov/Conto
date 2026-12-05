-- A consent started from the app and not yet completed. The random state ties the bank's redirect
-- back to this request, so a callback we didn't start is rejected.
create table consent_request (
    id           bigint generated always as identity primary key,
    state        text        not null unique,
    valid_until  timestamptz not null,           -- what the provider granted for the consent
    created_at   timestamptz not null default now(),
    completed_at timestamptz
);
