package com.ubnori.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.global.time.Times;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import com.ubnori.verification.DocumentPurger.PurgeResult;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * 증명서 파기를 실제 MySQL, S3Mock으로 확인한다. 여러 실행이 동시에 도는 상황은 실제로 커밋되어야 의미가 있어서 {@code @Transactional}을 쓰지
 * 않고, 끝나면 만든 데이터를 직접 지운다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DocumentPurgerTest {

    private static final String BUCKET = "ubnori-local";

    @Autowired DocumentPurger purger;
    @Autowired UserRepository userRepository;
    @Autowired UniversityRepository universityRepository;
    @Autowired VerificationRequestRepository requestRepository;
    @Autowired VerificationDocumentRepository documentRepository;
    @Autowired TransactionTemplate tx;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean S3Client s3;

    private Long userId;
    private Long universityId;
    private VerificationRequest request;
    private final LocalDateTime now = Times.now();

    @BeforeEach
    void setUp() {
        reset(s3);
        University university =
                universityRepository.save(
                        University.builder()
                                .name("파기테스트대학교-" + UUID.randomUUID())
                                .shortName("파기테")
                                .primaryColor("#14213D")
                                .active(true)
                                .build());
        universityId = university.getId();
        User user =
                userRepository.save(
                        User.builder()
                                .email("purge-" + UUID.randomUUID() + "@example.com")
                                .nickname("파기" + UUID.randomUUID().toString().substring(0, 8))
                                .build());
        userId = user.getId();
        request =
                requestRepository.save(
                        VerificationRequest.builder()
                                .user(user)
                                .university(university)
                                .academicStatus(AcademicStatus.ENROLLED)
                                .build());
    }

    @AfterEach
    void cleanUp() {
        jdbc.update(
                "DELETE FROM verification_document WHERE verification_request_id = ?",
                request.getId());
        jdbc.update("DELETE FROM verification_request WHERE id = ?", request.getId());
        jdbc.update("DELETE FROM users WHERE id = ?", userId);
        jdbc.update("DELETE FROM university WHERE id = ?", universityId);
    }

    // ---- 도우미 ----

    /** S3에 파일을 올리고, 파기 예정 시각을 정한 문서를 만든다. purgeAt이 null이면 아직 심사 전인 문서다. */
    private VerificationDocument document(LocalDateTime purgeAt, boolean uploaded) {
        String key = "verifications/%d/%s.pdf".formatted(userId, UUID.randomUUID());
        if (uploaded) {
            s3.putObject(b -> b.bucket(BUCKET).key(key), RequestBody.fromString("증명서"));
        }
        VerificationDocument document =
                VerificationDocument.builder()
                        .verificationRequest(request)
                        .s3Key(key)
                        .sha256("a".repeat(64))
                        .build();
        if (purgeAt != null) {
            document.schedulePurge(purgeAt);
        }
        return documentRepository.save(document);
    }

    private boolean existsInS3(String key) {
        try {
            s3.headObject(b -> b.bucket(BUCKET).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    private VerificationDocument reload(VerificationDocument document) {
        return tx.execute(
                status -> {
                    em.clear();
                    return documentRepository.findById(document.getId()).orElseThrow();
                });
    }

    private static boolean deletesKey(DeleteObjectRequest request, String key) {
        return request.key().equals(key);
    }

    // ---- 파기 ----

    @Test
    void 기간이_지난_문서는_파일이_지워지고_파기_시각이_남고_키와_해시는_그대로_남는다() {
        VerificationDocument due = document(now.minusDays(1), true);

        PurgeResult result = purger.purgeDue(now);

        assertThat(result).isEqualTo(new PurgeResult(1, 0));
        assertThat(existsInS3(due.getS3Key())).isFalse();
        VerificationDocument after = reload(due);
        assertThat(after.getPurgedAt())
                .isNotNull()
                .isBetween(now.minusSeconds(5), Times.now().plusSeconds(5));
        assertThat(after.getS3Key()).isEqualTo(due.getS3Key());
        assertThat(after.getSha256()).isEqualTo("a".repeat(64));
        assertThat(after.getPurgeAt()).isNotNull();
    }

    @Test
    void 정확히_파기_예정_시각이면_대상이다() {
        VerificationDocument exactly = document(now, true);

        assertThat(purger.purgeDue(now).purged()).isEqualTo(1);
        assertThat(existsInS3(exactly.getS3Key())).isFalse();
    }

    @Test
    void 아직_기간이_남았거나_심사_전이거나_이미_파기한_문서는_건드리지_않는다() {
        VerificationDocument future = document(now.plusDays(1), true);
        VerificationDocument notReviewed = document(null, true);
        VerificationDocument alreadyPurged = document(now.minusDays(40), false);
        jdbc.update(
                "UPDATE verification_document SET purged_at = NOW() WHERE id = ?",
                alreadyPurged.getId());

        PurgeResult result = purger.purgeDue(now);

        assertThat(result).isEqualTo(new PurgeResult(0, 0));
        assertThat(existsInS3(future.getS3Key())).isTrue();
        assertThat(existsInS3(notReviewed.getS3Key())).isTrue();
        assertThat(reload(future).getPurgedAt()).isNull();
        assertThat(reload(notReviewed).getPurgedAt()).isNull();
        // 이미 파기한 문서는 S3에 삭제를 다시 요청하지도 않는다.
        verify(s3, times(0))
                .deleteObject(
                        argThat(
                                (DeleteObjectRequest r) ->
                                        deletesKey(r, alreadyPurged.getS3Key())));
    }

    @Test
    void S3에_이미_없는_파일도_성공으로_처리한다_이전_실행이_지우고_기록만_실패한_경우() {
        VerificationDocument gone = document(now.minusDays(1), false);

        PurgeResult result = purger.purgeDue(now);

        assertThat(result).isEqualTo(new PurgeResult(1, 0));
        assertThat(reload(gone).getPurgedAt()).isNotNull();
    }

    @Test
    void 한_건이_실패해도_나머지는_계속_처리하고_실패한_건은_다음_실행에서_다시_시도한다() {
        VerificationDocument first = document(now.minusDays(3), true);
        VerificationDocument broken = document(now.minusDays(2), true);
        VerificationDocument last = document(now.minusDays(1), true);
        doThrow(new IllegalStateException("S3 장애"))
                .when(s3)
                .deleteObject(argThat((DeleteObjectRequest r) -> deletesKey(r, broken.getS3Key())));

        PurgeResult firstRun = purger.purgeDue(now);

        assertThat(firstRun).isEqualTo(new PurgeResult(2, 1));
        assertThat(reload(first).getPurgedAt()).isNotNull();
        assertThat(reload(last).getPurgedAt()).isNotNull();
        // 실패한 건은 기록도 파일도 그대로라서 다음 실행의 대상으로 남는다.
        assertThat(reload(broken).getPurgedAt()).isNull();
        assertThat(existsInS3(broken.getS3Key())).isTrue();

        reset(s3);
        PurgeResult secondRun = purger.purgeDue(now);

        assertThat(secondRun).isEqualTo(new PurgeResult(1, 0));
        assertThat(existsInS3(broken.getS3Key())).isFalse();
        assertThat(reload(broken).getPurgedAt()).isNotNull();
    }

    @Test
    void 두_실행이_동시에_돌아도_각_파일은_한_번만_지운다() throws Exception {
        List<VerificationDocument> documents = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            documents.add(document(now.minusDays(1), true));
        }
        // 삭제를 조금 느리게 해서, 두 실행이 같은 문서를 노릴 틈을 넓힌다.
        doAnswer(
                        invocation -> {
                            Thread.sleep(15);
                            return invocation.callRealMethod();
                        })
                .when(s3)
                .deleteObject(any(DeleteObjectRequest.class));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<PurgeResult>> runs = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            runs.add(
                    pool.submit(
                            () -> {
                                start.await();
                                return purger.purgeDue(now);
                            }));
        }
        start.countDown();
        int purgedTotal = 0;
        for (Future<PurgeResult> run : runs) {
            PurgeResult result = run.get();
            assertThat(result.failed()).isZero();
            purgedTotal += result.purged();
        }
        pool.shutdown();

        // 두 실행의 처리 건수를 합치면 정확히 24건이고, 문서마다 삭제 요청은 한 번뿐이다.
        assertThat(purgedTotal).isEqualTo(24);
        for (VerificationDocument document : documents) {
            verify(s3, times(1))
                    .deleteObject(
                            argThat((DeleteObjectRequest r) -> deletesKey(r, document.getS3Key())));
            assertThat(reload(document).getPurgedAt()).isNotNull();
        }
    }

    @Test
    void 처리할_문서가_없으면_아무것도_하지_않는다() {
        assertThat(purger.purgeDue(now)).isEqualTo(new PurgeResult(0, 0));
    }
}
