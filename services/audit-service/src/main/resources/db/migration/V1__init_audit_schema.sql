CREATE TABLE audit_batch_checkpoint (
    topic           VARCHAR(128) NOT NULL,
    partition_id    INT          NOT NULL,
    last_offset     BIGINT       NOT NULL DEFAULT -1,
    last_hash       CHAR(64)     NOT NULL,
    last_object_key VARCHAR(255),
    total_records   BIGINT       NOT NULL DEFAULT 0,
    version         BIGINT       NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (topic, partition_id)
);

CREATE TABLE audit_batch_manifest (
    id              CHAR(26)     PRIMARY KEY,
    topic           VARCHAR(128) NOT NULL,
    partition_id    INT          NOT NULL,
    start_offset    BIGINT       NOT NULL,
    end_offset      BIGINT       NOT NULL,
    object_key      VARCHAR(255) NOT NULL UNIQUE,
    first_prev_hash CHAR(64)     NOT NULL,
    last_hash       CHAR(64)     NOT NULL,
    file_sha256     CHAR(64)     NOT NULL,
    record_count    INT          NOT NULL CHECK (record_count > 0),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_audit_manifest_range UNIQUE (topic, partition_id, start_offset, end_offset)
);

CREATE INDEX idx_audit_manifest_partition_offset
    ON audit_batch_manifest (topic, partition_id, start_offset ASC);
