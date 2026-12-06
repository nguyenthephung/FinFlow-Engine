package io.finflow.audit.infrastructure;

import io.finflow.audit.config.AuditProperties;
import io.finflow.audit.domain.AuditHashChain;
import io.finflow.audit.domain.AuditStorageException;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Component
public class MinioAuditWormStorage implements AuditWormStorage {

    public static final String META_FIRST_HASH = "first-hash";
    public static final String META_LAST_HASH = "last-hash";
    public static final String META_RECORD_COUNT = "record-count";
    public static final String META_FILE_SHA256 = "file-sha256";
    private static final String CONTENT_TYPE_NDJSON = "application/x-ndjson";

    private final S3Client s3Client;
    private final String bucket;

    public MinioAuditWormStorage(S3Client auditS3Client, AuditProperties properties) {
        this.s3Client = auditS3Client;
        this.bucket = properties.minio().bucket();
    }

    @Override
    public boolean existsWithMatchingSha256(String objectKey, String expectedFileSha256) {
        try {
            HeadObjectResponse head = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build());
            String storedSha = head.metadata().get(META_FILE_SHA256);
            if (storedSha != null) {
                return expectedFileSha256.equalsIgnoreCase(storedSha);
            }
            byte[] existingBytes = getObjectBytes(objectKey);
            return expectedFileSha256.equalsIgnoreCase(AuditHashChain.sha256Hex(existingBytes));
        } catch (NoSuchKeyException ex) {
            return false;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            throw new AuditStorageException("Failed to stat MinIO object: " + objectKey, ex);
        } catch (Exception ex) {
            throw new AuditStorageException("Failed to stat MinIO object: " + objectKey, ex);
        }
    }

    @Override
    public void putBatchObject(String objectKey, byte[] content, Map<String, String> userMetadata) {
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .contentType(CONTENT_TYPE_NDJSON)
                    .metadata(userMetadata)
                    .build();
            s3Client.putObject(request, RequestBody.fromBytes(content));
        } catch (Exception ex) {
            throw new AuditStorageException("Failed to upload audit batch to MinIO: " + objectKey, ex);
        }
    }

    @Override
    public List<String> listObjectKeys(String prefix) {
        try {
            List<String> keys = new ArrayList<>();
            String continuationToken = null;
            do {
                ListObjectsV2Request.Builder builder = ListObjectsV2Request.builder()
                        .bucket(bucket)
                        .prefix(prefix);
                if (continuationToken != null) {
                    builder.continuationToken(continuationToken);
                }
                ListObjectsV2Response response = s3Client.listObjectsV2(builder.build());
                for (S3Object obj : response.contents()) {
                    keys.add(obj.key());
                }
                continuationToken = response.isTruncated() ? response.nextContinuationToken() : null;
            } while (continuationToken != null);

            Collections.sort(keys);
            return keys;
        } catch (Exception ex) {
            throw new AuditStorageException("Failed to list MinIO objects with prefix: " + prefix, ex);
        }
    }

    @Override
    public byte[] getObjectBytes(String objectKey) {
        try {
            ResponseBytes<GetObjectResponse> response = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build());
            return response.asByteArray();
        } catch (Exception ex) {
            throw new AuditStorageException("Failed to read MinIO object: " + objectKey, ex);
        }
    }
}
