-- The ledger's tables. Spring runs this at every start, so every statement
-- must be safe to run again.

CREATE TABLE IF NOT EXISTS accounts (
    id             BIGSERIAL PRIMARY KEY,
    name           TEXT NOT NULL UNIQUE,
    allow_negative BOOLEAN NOT NULL DEFAULT false
);

CREATE TABLE IF NOT EXISTS transfers (
    id              BIGSERIAL PRIMARY KEY,
    -- UNIQUE: one key can make only one transfer, even when requests race.
    idempotency_key TEXT NOT NULL UNIQUE,
    from_account    BIGINT NOT NULL REFERENCES accounts (id),
    to_account      BIGINT NOT NULL REFERENCES accounts (id),
    amount          BIGINT NOT NULL CHECK (amount > 0),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS entries (
    id          BIGSERIAL PRIMARY KEY,
    transfer_id BIGINT NOT NULL REFERENCES transfers (id),
    account_id  BIGINT NOT NULL REFERENCES accounts (id),
    amount      BIGINT NOT NULL CHECK (amount <> 0)
);

-- A balance is the sum of one account's entries, so look them up by account.
CREATE INDEX IF NOT EXISTS entries_account_id_idx ON entries (account_id);

-- Money coming in from outside is taken from this account, so it may go below zero.
-- WHERE NOT EXISTS, so a restart doesn't use up an id.
INSERT INTO accounts (name, allow_negative)
SELECT 'external', true
WHERE NOT EXISTS (SELECT 1 FROM accounts WHERE name = 'external');
