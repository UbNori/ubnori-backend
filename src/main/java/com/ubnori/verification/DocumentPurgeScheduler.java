package com.ubnori.verification;

import com.ubnori.global.time.Times;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 정해진 시각에 만료된 증명서를 파기한다. 시각은 {@code ubnori.purge.cron}(서울 시각 기준, 기본 매일 새벽 4시)이고, {@code -}로 두면 끈다.
 * 서버가 여러 대여도 문서 단위로 행을 잠가 처리하므로 모두 이 작업을 돌려도 같은 파일을 두 번 처리하지 않는다.
 *
 * <p>S3 버킷의 수명 주기(Lifecycle) 규칙이 보관 기간 뒤에 같은 파일을 한 번 더 지워 이중으로 보장한다(인프라 설정). 이 작업이 놓친 파일이 있어도 그쪽이
 * 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentPurgeScheduler {

    private final DocumentPurger purger;

    @Scheduled(cron = "${ubnori.purge.cron}", zone = "Asia/Seoul")
    public void run() {
        try {
            DocumentPurger.PurgeResult result = purger.purgeDue(Times.now());
            if (result.failed() > 0) {
                log.error(
                        "증명서 파기를 마쳤지만 실패한 건이 있습니다. 파기={}, 실패={}", result.purged(), result.failed());
            } else {
                log.info("증명서 파기를 마쳤습니다. 파기={}", result.purged());
            }
        } catch (RuntimeException e) {
            // 한 번 실패해도 스케줄러가 멈추지 않게 한다. 다음 실행에서 다시 한다.
            log.error("증명서 파기 작업이 실패했습니다.", e);
        }
    }
}
