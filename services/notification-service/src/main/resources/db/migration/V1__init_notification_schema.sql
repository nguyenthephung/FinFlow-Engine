CREATE TABLE notification_log (
    event_id   CHAR(26)     NOT NULL,
    channel    VARCHAR(16)  NOT NULL CHECK (channel IN ('INBOX_WS', 'SMS', 'EMAIL')),
    status     VARCHAR(16)  NOT NULL CHECK (status IN ('PROCESSING', 'SENT', 'FAILED', 'DLT')),
    attempts   INT          NOT NULL DEFAULT 1,
    last_error VARCHAR(512),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at    TIMESTAMPTZ,
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (event_id, channel)
);

CREATE INDEX idx_notification_log_status ON notification_log (status, updated_at DESC);

CREATE TABLE user_inbox (
    id          CHAR(26)     PRIMARY KEY,
    user_id     VARCHAR(64)  NOT NULL,
    event_id    CHAR(26)     NOT NULL UNIQUE,
    transfer_id CHAR(26)     NOT NULL,
    event_type  VARCHAR(64)  NOT NULL,
    title       VARCHAR(128) NOT NULL,
    body        VARCHAR(512) NOT NULL,
    trace_id    VARCHAR(64),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    read_at     TIMESTAMPTZ
);

CREATE INDEX idx_user_inbox_user_id ON user_inbox (user_id, id DESC);
CREATE INDEX idx_user_inbox_unread  ON user_inbox (user_id, created_at DESC)
    WHERE read_at IS NULL;
