package com.ubnori.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class ReportTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 15, 0);

    private static Report report() {
        return Report.builder()
                .reporterId(1L)
                .targetUserId(2L)
                .gameKey("game-1")
                .reason(ReportReason.BAD_MANNERS)
                .build();
    }

    @Test
    void 새_신고는_대기_상태다() {
        Report report = report();

        assertThat(report.getStatus()).isEqualTo(ReportStatus.OPEN);
        assertThat(report.getAction()).isNull();
        assertThat(report.getHandledBy()).isNull();
    }

    @Test
    void 조치하면_RESOLVED가_되고_누가_언제_했는지_남는다() {
        Report report = report();

        report.resolve(ReportAction.SUSPEND, 9L, NOW);

        assertThat(report.getStatus()).isEqualTo(ReportStatus.RESOLVED);
        assertThat(report.getAction()).isEqualTo(ReportAction.SUSPEND);
        assertThat(report.getHandledBy()).isEqualTo(9L);
        assertThat(report.getHandledAt()).isEqualTo(NOW);
    }

    @Test
    void 기각하면_조치_없이_DISMISSED가_된다() {
        Report report = report();

        report.dismiss(9L, NOW);

        assertThat(report.getStatus()).isEqualTo(ReportStatus.DISMISSED);
        assertThat(report.getAction()).isNull();
        assertThat(report.getHandledBy()).isEqualTo(9L);
    }

    @Test
    void 처리한_신고는_다시_처리할_수_없다() {
        Report report = report();
        report.dismiss(9L, NOW);

        assertThatThrownBy(() -> report.resolve(ReportAction.SUSPEND, 9L, NOW))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> report.dismiss(9L, NOW)).isInstanceOf(IllegalStateException.class);
    }
}
