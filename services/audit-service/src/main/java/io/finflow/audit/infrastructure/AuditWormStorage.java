package io.finflow.audit.infrastructure;

import java.util.List;
import java.util.Map;

/**
 * Abstraction over MinIO WORM / S3 storage for hash-chained audit .jsonl batch files.
 */
public interface AuditWormStorage {

    boolean existsWithMatchingSha256(String objectKey, String expectedFileSha256);

    void putBatchObject(String objectKey, byte[] content, Map<String, String> userMetadata);

    List<String> listObjectKeys(String prefix);

    byte[] getObjectBytes(String objectKey);
}
