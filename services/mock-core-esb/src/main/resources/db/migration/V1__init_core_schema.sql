CREATE TABLE core_account (
    account_no  VARCHAR(32)    PRIMARY KEY,
    owner_name  VARCHAR(128)   NOT NULL,
    balance     NUMERIC(19, 2) NOT NULL CHECK (balance >= 0),
    currency    CHAR(3)        NOT NULL DEFAULT 'VND',
    status      VARCHAR(16)    NOT NULL DEFAULT 'ACTIVE'
                               CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    version     BIGINT         NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE TABLE core_ledger_entry (
    id           CHAR(26)       PRIMARY KEY,
    external_ref CHAR(26)       NOT NULL UNIQUE,
    core_txn_id  VARCHAR(64)    NOT NULL UNIQUE,
    from_account VARCHAR(32)    NOT NULL REFERENCES core_account (account_no),
    to_account   VARCHAR(32)    NOT NULL REFERENCES core_account (account_no),
    amount       NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    currency     CHAR(3)        NOT NULL DEFAULT 'VND',
    description  VARCHAR(255),
    status       VARCHAR(16)    NOT NULL DEFAULT 'POSTED'
                                CHECK (status IN ('POSTED', 'REVERSED')),
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT chk_core_ledger_distinct_accounts CHECK (from_account <> to_account)
);

CREATE INDEX idx_core_ledger_from_created ON core_ledger_entry (from_account, created_at DESC);
CREATE INDEX idx_core_ledger_to_created   ON core_ledger_entry (to_account, created_at DESC);
CREATE INDEX idx_core_ledger_created_at   ON core_ledger_entry (created_at);
