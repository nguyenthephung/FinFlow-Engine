ALTER TABLE outbox_event
    ADD COLUMN locked_until TIMESTAMPTZ,
    ADD COLUMN retry_count  INT          NOT NULL DEFAULT 0,
    ADD COLUMN last_error   VARCHAR(512);

DROP INDEX IF EXISTS idx_outbox_pending;
CREATE INDEX idx_outbox_pending ON outbox_event (created_at ASC, id ASC)
    WHERE status = 'NEW';

CREATE TABLE recon_exception (
    id              CHAR(26)       PRIMARY KEY,
    recon_date      DATE           NOT NULL,
    transfer_id     CHAR(26)       NOT NULL,
    type            VARCHAR(32)    NOT NULL CHECK (type IN (
                        'MISSING_IN_CORE',
                        'MISSING_IN_PAYMENT',
                        'AMOUNT_MISMATCH',
                        'STATUS_MISMATCH'
                    )),
    our_status      VARCHAR(24),
    core_status     VARCHAR(24),
    our_amount      NUMERIC(19, 2),
    core_amount     NUMERIC(19, 2),
    core_txn_id     VARCHAR(64),
    status          VARCHAR(16)    NOT NULL DEFAULT 'OPEN' CHECK (status IN (
                        'OPEN', 'INVESTIGATING', 'RESOLVED'
                    )),
    resolution_note VARCHAR(255),
    version         BIGINT         NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT uq_recon_exception_date_transfer_type UNIQUE (recon_date, transfer_id, type)
);

CREATE INDEX idx_recon_exception_date_status ON recon_exception (recon_date DESC, status);
CREATE INDEX idx_transfer_created_at         ON transfer (created_at);
