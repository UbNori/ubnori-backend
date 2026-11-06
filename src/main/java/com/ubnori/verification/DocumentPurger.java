package com.ubnori.verification;

import com.ubnori.global.storage.StorageProperties;
import com.ubnori.global.time.Times;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * 보관 기간(심사 후 30일)이 지난 증명서를 S3에서 지우고 지웠다고 기록한다. 키·해시 같은 메타데이터는 남긴다.
 *
 * <p>순서와 단위가 중요하다.
 *
 * <ul>
 *   <li><b>S3를 먼저 지우고 그다음 기록한다.</b> 기록하다 실패하면 다음 실행이 다시 지우려 한다(S3 삭제는 이미 없어도 성공이다). 반대로 기록부터 하면 삭제가
 *       실패했을 때 파일이 영원히 남는다.
 *   <li><b>문서 한 건씩 짧은 트랜잭션</b>으로 처리한다. 그 행만 잠가서(다른 서버가 이미 잡은 행은 건너뛴다) 같은 파일을 두 번 처리하지 않고, 느린 S3가 오래
 *       잠금을 붙들지 않는다.
 *   <li>한 건이 실패해도 나머지는 계속한다. 실패한 문서는 파기 기록이 없어 다음 실행에서 다시 시도된다.
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentPurger {

    /** 한 번의 실행 결과. */
    public record PurgeResult(int purged, int failed) {}

    private final VerificationDocumentRepository documentRepository;
    private final S3Client s3;
    private final StorageProperties properties;
    private final TransactionTemplate transactionTemplate;

    /** 문서 한 건을 처리한 결과. purged가 false면 파일 삭제가 실패한 것이다. */
    private record Step(long documentId, boolean purged) {}

    /** 파기 예정 시각이 {@code now}까지 지난 문서를 모두 처리한다. */
    public PurgeResult purgeDue(LocalDateTime now) {
        int purged = 0;
        int failed = 0;
        // 번호 순으로 한 번씩만 훑는다. 실패한 문서를 같은 실행에서 계속 다시 집어 무한히 도는 일이 없다.
        long lastId = 0;
        while (true) {
            final long after = lastId;
            Step step;
            try {
                step = transactionTemplate.execute(status -> purgeNext(now, after));
            } catch (RuntimeException e) {
                // 어느 문서에서 실패했는지 알 수 없는 오류(예: DB 연결). 같은 자리를 반복하지 않도록 여기서 끝낸다.
                log.error("증명서 파기를 중단합니다. 마지막으로 본 문서 번호={}", after, e);
                return new PurgeResult(purged, failed + 1);
            }
            if (step == null) {
                return new PurgeResult(purged, failed);
            }
            if (step.purged()) {
                purged++;
            } else {
                failed++;
            }
            lastId = step.documentId();
        }
    }

    /**
     * 다음 문서 하나를 잠그고 지운다. 처리할 문서가 없으면 null이다. 삭제가 실패해도 예외를 던지지 않고 실패로 알린다. 던지면 호출한 쪽이 어느 문서에서 실패했는지
     * 몰라 같은 문서를 다시 집게 된다(아무것도 바꾸지 않았으니 되돌릴 것은 없다).
     */
    private Step purgeNext(LocalDateTime now, long afterId) {
        Optional<VerificationDocument> next =
                documentRepository
                        .findFirstByPurgedAtIsNullAndPurgeAtLessThanEqualAndIdGreaterThanOrderByIdAsc(
                                now, afterId);
        if (next.isEmpty()) {
            return null;
        }
        VerificationDocument document = next.get();
        try {
            s3.deleteObject(b -> b.bucket(properties.bucket()).key(document.getS3Key()));
        } catch (RuntimeException e) {
            log.error("증명서 파일을 지우지 못했습니다. 다음 실행에서 다시 시도합니다. documentId={}", document.getId(), e);
            return new Step(document.getId(), false);
        }
        document.markPurged(Times.now());
        return new Step(document.getId(), true);
    }
}
