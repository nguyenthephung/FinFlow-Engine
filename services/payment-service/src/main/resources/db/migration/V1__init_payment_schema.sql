CREATE TABLE idempotency_key (
    user_id       VARCHAR(64) NOT NULL,
    idem_key      UUID        NOT NULL,
    request_hash  CHAR(64)    NOT NULL,
    status        VARCHAR(16) NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    transfer_id   CHAR(26),
    response_code INT,
    response_body JSONB,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, idem_key)
);

CREATE TABLE transfer (
    id             CHAR(26)       PRIMARY KEY,
    user_id        VARCHAR(64)    NOT NULL,
    idem_key       UUID           NOT NULL,
    from_account   VARCHAR(32)    NOT NULL,
    to_account     VARCHAR(32)    NOT NULL,
    amount         NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    fee            NUMERIC(19, 2) NOT NULL DEFAULT 0.00 CHECK (fee >= 0),
    currency       CHAR(3)        NOT NULL DEFAULT 'VND',
    description    VARCHAR(255),
    status         VARCHAR(24)    NOT NULL CHECK (status IN (
                       'PROCESSING', 'PENDING_VERIFY', 'MANUAL_REVIEW', 'SUCCESS', 'FAILED'
                   )),
    core_txn_id    VARCHAR(64),
    fail_code      VARCHAR(64),
    next_check_at  TIMESTAMPTZ,
    check_attempts INT            NOT NULL DEFAULT 0,
    version        BIGINT         NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT chk_transfer_distinct_accounts CHECK (from_account <> to_account),
    CONSTRAINT uq_transfer_user_idem UNIQUE (user_id, idem_key)
);

CREATE INDEX idx_transfer_reconcile ON transfer (status, next_check_at)
    WHERE status IN ('PROCESSING', 'PENDING_VERIFY');
CREATE INDEX idx_transfer_from_created ON transfer (from_account, created_at DESC);

CREATE TABLE outbox_event (
    id           CHAR(26)    PRIMARY KEY,
    aggregate_id CHAR(26)    NOT NULL,
    topic        VARCHAR(64) NOT NULL,
    event_key    VARCHAR(64) NOT NULL,
    event_type   VARCHAR(64) NOT NULL,
    payload      JSONB       NOT NULL,
    trace_id     VARCHAR(64),
    status       VARCHAR(16) NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'SENT')),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at      TIMESTAMPTZ
);

CREATE INDEX idx_outbox_pending ON outbox_event (status, created_at)
    WHERE status = 'NEW';
CREATE INDEX idx_outbox_aggregate ON outbox_event (aggregate_id, created_at);
