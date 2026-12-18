package com.ubnori.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class VerificationDocumentForgetTest {

    private final LocalDateTime now = LocalDateTime.of(2026, 12, 18, 10, 0);

    private static VerificationDocument document() {
        return VerificationDocument.builder()
                .s3Key("verifications/a.pdf")
                .sha256("a".repeat(64))
                .build();
    }

    @Test
    void 파기_전_문서는_해시를_지우고_파기_시각을_지금으로_당긴다() {
        VerificationDocument document = document();
        document.schedulePurge(now.plusDays(30));

        document.forget(now);

        assertThat(document.getSha256()).isNull();
        assertThat(document.getPurgeAt()).isEqualTo(now);
        assertThat(document.getPurgedAt()).isNull();
    }

    @Test
    void 이미_파기한_문서는_해시만_지우고_파기_시각은_그대로_둔다() {
        VerificationDocument document = document();
        document.schedulePurge(now.minusDays(2));
        document.markPurged(now.minusDays(1));

        document.forget(now);

        assertThat(document.getSha256()).isNull();
        assertThat(document.getPurgeAt()).isEqualTo(now.minusDays(2));
        assertThat(document.getPurgedAt()).isEqualTo(now.minusDays(1));
    }
}
