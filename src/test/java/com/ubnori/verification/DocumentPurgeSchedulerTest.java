package com.ubnori.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ubnori.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;

class DocumentPurgeSchedulerTest {

    @Test
    void 한_번_실패해도_예외를_밖으로_내보내지_않아_스케줄러가_멈추지_않는다() {
        DocumentPurger purger = mock(DocumentPurger.class);
        when(purger.purgeDue(any(LocalDateTime.class)))
                .thenThrow(new IllegalStateException("DB 장애"));

        assertThatCode(() -> new DocumentPurgeScheduler(purger).run()).doesNotThrowAnyException();
        verify(purger).purgeDue(any(LocalDateTime.class));
    }

    @Test
    void 실패한_건이_있어도_정상적으로_끝난다() {
        DocumentPurger purger = mock(DocumentPurger.class);
        when(purger.purgeDue(any(LocalDateTime.class)))
                .thenReturn(new DocumentPurger.PurgeResult(3, 1));

        assertThatCode(() -> new DocumentPurgeScheduler(purger).run()).doesNotThrowAnyException();
    }

    /** 실제 설정으로 서버를 띄웠을 때 파기 작업이 등록되어 있다. */
    @Import(TestcontainersConfiguration.class)
    @SpringBootTest
    static class Registered {

        @Autowired ScheduledAnnotationBeanPostProcessor processor;

        @Test
        void 매일_새벽_4시_크론으로_등록된다() {
            Set<String> crons =
                    processor.getScheduledTasks().stream()
                            .map(ScheduledTask::getTask)
                            .filter(CronTask.class::isInstance)
                            .map(task -> ((CronTask) task).getExpression())
                            .collect(Collectors.toSet());

            assertThat(crons).contains("0 0 4 * * *");
        }
    }
}
