package io.finflow.audit.domain;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class AuditHashChainTest {

    @Test
    void computeRecordHash_differentKeyOrdering_producesIdenticalHash() {
        JsonNode a = AuditHashChain.canonicalMapper().readTree(
                "{\"z\":1,\"a\":{\"d\":4,\"b\":2},\"amount\":1500000.00}"
        );
        JsonNode b = AuditHashChain.canonicalMapper().readTree(
                "{\"amount\":1500000.00,\"a\":{\"b\":2,\"d\":4},\"z\":1}"
        );

        String hashA = AuditHashChain.computeRecordHash(AuditHashChain.GENESIS_HASH, a);
        String hashB = AuditHashChain.computeRecordHash(AuditHashChain.GENESIS_HASH, b);

        assertThat(hashA).hasSize(64).isEqualTo(hashB);
    }

    @Test
    void objectKey_zeroPadded20Digits_parsesRoundTrip() {
        String key = AuditHashChain.objectKey("audit.events", 2, 0L, 49L);

        assertThat(key).isEqualTo("audit/audit.events/2/00000000000000000000-00000000000000000049.jsonl");
        var parsed = AuditHashChain.parseObjectKey(key);
        assertThat(parsed).isPresent();
        assertThat(parsed.get().topic()).isEqualTo("audit.events");
        assertThat(parsed.get().partition()).isEqualTo(2);
        assertThat(parsed.get().startOffset()).isEqualTo(0L);
        assertThat(parsed.get().endOffset()).isEqualTo(49L);
    }
}
