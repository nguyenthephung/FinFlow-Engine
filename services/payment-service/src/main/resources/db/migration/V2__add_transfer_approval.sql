CREATE TABLE transfer_approval (
    id                CHAR(26)       PRIMARY KEY,
    maker_id          VARCHAR(64)    NOT NULL,
    checker_id        VARCHAR(64),
    from_account      VARCHAR(32)    NOT NULL,
    to_account        VARCHAR(32)    NOT NULL,
    amount            NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    currency          CHAR(3)        NOT NULL DEFAULT 'VND',
    description       VARCHAR(255),
    status            VARCHAR(24)    NOT NULL CHECK (status IN (
                          'DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'RETURNED'
                      )),
    decision_reason   VARCHAR(255),
    transfer_id       CHAR(26)       UNIQUE REFERENCES transfer (id),
    transfer_idem_key UUID           NOT NULL UNIQUE,
    version           BIGINT         NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    submitted_at      TIMESTAMPTZ,
    decided_at        TIMESTAMPTZ,
    CONSTRAINT chk_approval_distinct_accounts CHECK (from_account <> to_account),
    CONSTRAINT chk_approval_checker_not_maker CHECK (checker_id IS NULL OR checker_id <> maker_id)
);

CREATE INDEX idx_approval_status_created ON transfer_approval (status, created_at DESC);
CREATE INDEX idx_approval_maker_created  ON transfer_approval (maker_id, created_at DESC);

CREATE INDEX idx_transfer_manual_review ON transfer (updated_at DESC)
    WHERE status = 'MANUAL_REVIEW';
