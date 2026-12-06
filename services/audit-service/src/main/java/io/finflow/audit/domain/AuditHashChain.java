package io.finflow.audit.domain;

import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic SHA-256 Hash Chain utility for FinFlow Audit WORM:
 * hash(n) = SHA-256_hex_lower(prevHash + canonicalJson(record))
 */
public final class AuditHashChain {

    public static final String GENESIS_HASH =
            "0000000000000000000000000000000000000000000000000000000000000000";

    private static final Pattern OBJECT_KEY_PATTERN = Pattern.compile(
            "^audit/([^/]+)/(\\d+)/(\\d{20})-(\\d{20})\\.jsonl$"
    );

    private static final JsonMapper CANONICAL_MAPPER = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
            .build();

    private AuditHashChain() {
    }

    public static JsonMapper canonicalMapper() {
        return CANONICAL_MAPPER;
    }

    /**
     * Recursively sorts all JSON object keys lexicographically and serializes compactly (no extra whitespace).
     */
    public static String canonicalJson(JsonNode node) {
        JsonNode canonical = canonicalizeNode(node);
        return CANONICAL_MAPPER.writeValueAsString(canonical);
    }

    public static JsonNode canonicalizeNode(JsonNode node) {
        if (node == null || node.isNull()) {
            return CANONICAL_MAPPER.nullNode();
        }
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                sorted.put(entry.getKey(), canonicalizeNode(entry.getValue()));
            }
            ObjectNode result = CANONICAL_MAPPER.createObjectNode();
            for (Map.Entry<String, JsonNode> entry : sorted.entrySet()) {
                result.set(entry.getKey(), entry.getValue());
            }
            return result;
        }
        if (node.isArray()) {
            ArrayNode arr = CANONICAL_MAPPER.createArrayNode();
            for (JsonNode item : node) {
                arr.add(canonicalizeNode(item));
            }
            return arr;
        }
        return node;
    }

    public static String computeRecordHash(String prevHash, JsonNode recordNode) {
        String canonical = canonicalJson(recordNode);
        String input = prevHash + canonical;
        return sha256Hex(input.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(bytes);
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    public static String objectKey(String topic, int partition, long startOffset, long endOffset) {
        return String.format("audit/%s/%d/%020d-%020d.jsonl", topic, partition, startOffset, endOffset);
    }

    public static String topicPrefix(String topic) {
        return "audit/" + topic + "/";
    }

    public static String partitionPrefix(String topic, int partition) {
        return "audit/" + topic + "/" + partition + "/";
    }

    public static Optional<ParsedObjectKey> parseObjectKey(String objectKey) {
        if (objectKey == null) {
            return Optional.empty();
        }
        Matcher matcher = OBJECT_KEY_PATTERN.matcher(objectKey);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new ParsedObjectKey(
                matcher.group(1),
                Integer.parseInt(matcher.group(2)),
                Long.parseLong(matcher.group(3)),
                Long.parseLong(matcher.group(4))
        ));
    }

    public record ParsedObjectKey(String topic, int partition, long startOffset, long endOffset) {
    }
}
