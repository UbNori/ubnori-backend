package com.ubnori.admin;

import static com.ubnori.verification.VerificationTestSupport.enrollMfa;
import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.moderation.Report;
import com.ubnori.moderation.ReportReason;
import com.ubnori.moderation.ReportRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import com.ubnori.verification.VerificationTestSupport.Member;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 처리가 겹칠 때. 요청마다 커밋해야 해서 트랜잭션 없이 돌리고 끝나면 지운다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AdminSanctionConcurrencyTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ReportRepository reports;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager transactionManager;

    private final List<Long> userIds = new ArrayList<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    @AfterEach
    void cleanUp() {
        pool.shutdownNow();
        userIds.forEach(id -> jdbc.update("DELETE FROM admin_audit_log WHERE admin_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM report WHERE reporter_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM admin_totp WHERE user_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM user_consent WHERE user_id = ?", id));
        userIds.forEach(id -> jdbc.update("DELETE FROM users WHERE id = ?", id));
    }

    private Member active(String prefix) throws Exception {
        Member member = signupAndLogin(mvc, prefix);
        userIds.add(member.id());
        jdbc.update("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", member.id());
        return member;
    }

    private Member admin(String prefix) throws Exception {
        Member member = active(prefix);
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", member.id());
        return enrollMfa(mvc, member);
    }

    private long report(Member reporter, Member target) {
        return reports.saveAndFlush(
                        Report.builder()
                                .reporterId(reporter.id())
                                .targetUserId(target.id())
                                .gameKey("동시-판")
                                .reason(ReportReason.CHEATING)
                                .build())
                .getId();
    }

    private int resolve(Member by, long reportId, String action) throws Exception {
        return mvc.perform(
                        post("/api/admin/reports/" + reportId + "/resolve")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + by.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"action\":\"%s\"}".formatted(action)))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private Map<String, Object> user(long id) {
        return jdbc.queryForMap("SELECT * FROM users WHERE id = ?", id);
    }

    @Test
    void 여러_관리자가_동시에_처리해도_한_번만_처리되고_결과가_서로_맞는다() throws Exception {
        Member target = active("동시대상");
        long reportId = report(active("동시알림"), target);
        List<Member> admins = List.of(admin("제재관A"), admin("제재관B"), admin("제재관C"), admin("제재관D"));

        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < admins.size(); i++) {
            Member by = admins.get(i);
            String action = i % 2 == 0 ? "SUSPEND" : "DISMISS";
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                return resolve(by, reportId, action);
                            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
            statuses.add(result.get(30, TimeUnit.SECONDS));
        }

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(3);
        boolean suspended = statuses.indexOf(200) % 2 == 0;
        assertThat(user(target.id()).get("account_status"))
                .isEqualTo(suspended ? "SUSPENDED" : "ACTIVE");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM report WHERE id = ?", String.class, reportId))
                .isEqualTo(suspended ? "RESOLVED" : "DISMISSED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM admin_audit_log WHERE action IN"
                                        + " ('SUSPEND_USER', 'DISMISS_REPORT') AND admin_id IN"
                                        + " (?, ?, ?, ?)",
                                Integer.class,
                                admins.stream().map(Member::id).toArray()))
                .isEqualTo(1);
    }

    /** 게임 결과 저장처럼 회원 행을 잠그고 고치는 중에 정지하면, 어느 쪽 변경도 사라지지 않아야 한다. */
    @Test
    void 회원_행을_잠근_저장이_끝나기를_기다렸다가_정지해_서로의_변경을_덮지_않는다() throws Exception {
        Member target = active("잠금대상");
        long reportId = report(active("잠금알림"), target);
        Member by = admin("잠금관리");
        int before = (int) user(target.id()).get("mmr");
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> saving =
                pool.submit(
                        () ->
                                new TransactionTemplate(transactionManager)
                                        .executeWithoutResult(
                                                status -> {
                                                    User user =
                                                            users.findByIdForUpdate(target.id())
                                                                    .orElseThrow();
                                                    user.applyRatedGame(16);
                                                    locked.countDown();
                                                    await(release);
                                                }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        Future<Integer> resolving = pool.submit(() -> resolve(by, reportId, "SUSPEND"));
        assertThatThrownBy(() -> resolving.get(500, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);
        release.countDown();

        saving.get(10, TimeUnit.SECONDS);
        assertThat(resolving.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        assertThat(user(target.id()))
                .containsEntry("mmr", before + 16)
                .containsEntry("account_status", "SUSPENDED");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
