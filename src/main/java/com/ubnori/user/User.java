package com.ubnori.user;

import com.ubnori.global.entity.BaseTimeEntity;
import com.ubnori.university.University;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "users")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseTimeEntity {

    private static final int INITIAL_MMR = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 255)
    private String email;

    /** 소셜 로그인 전용 계정은 null. */
    @Column(length = 100)
    private String passwordHash;

    @Column(nullable = false, length = 30)
    private String nickname;

    /** 학적 인증이 승인되면 확정된다. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "university_id")
    private University university;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private AcademicStatus academicStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private AccountStatus accountStatus;

    /** 정지하기 전의 상태. 정지 중일 때만 있다. */
    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private AccountStatus statusBeforeSuspension;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(nullable = false)
    private int mmr;

    /** MMR에 반영한 판 수. 1 이상이어야 랭킹에 오른다. */
    @Column(nullable = false)
    private int ratedGames;

    @Builder
    private User(String email, String passwordHash, String nickname, Role role) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.nickname = nickname;
        this.accountStatus = AccountStatus.PENDING_VERIFICATION;
        this.role = role == null ? Role.USER : role;
        this.mmr = INITIAL_MMR;
    }

    /**
     * 학적 인증을 신청해 심사 중이 된다. 인증 전이거나 반려된 회원만 할 수 있다. 호출하는 쪽(서비스)이 이미 상태를 확인해 알맞은 오류를 내지만, 어긋난 전이가 조용히
     * 저장되지 않도록 여기서도 막는다.
     */
    public void submitVerification() {
        if (accountStatus != AccountStatus.PENDING_VERIFICATION
                && accountStatus != AccountStatus.REJECTED) {
            throw new IllegalStateException("학적 인증을 신청할 수 없는 상태입니다: " + accountStatus);
        }
        this.accountStatus = AccountStatus.UNDER_REVIEW;
    }

    /** 학적 인증이 승인된다. 학교와 학적 상태가 확정되고 계정이 ACTIVE가 된다. 심사 중일 때만 가능하다. */
    public void approveVerification(University university, AcademicStatus academicStatus) {
        requireUnderReview();
        this.university = university;
        this.academicStatus = academicStatus;
        this.accountStatus = AccountStatus.ACTIVE;
    }

    /** 학적 인증이 반려된다. 심사 중일 때만 가능하고, 반려된 회원은 다시 신청할 수 있다. */
    public void rejectVerification() {
        requireUnderReview();
        this.accountStatus = AccountStatus.REJECTED;
    }

    /** 승인된 변경 신청대로 학적 상태만 바꾼다. 학교와 계정 상태는 그대로다. 인증을 마친(ACTIVE) 회원만 가능하다. */
    public void changeAcademicStatus(AcademicStatus academicStatus) {
        if (accountStatus != AccountStatus.ACTIVE) {
            throw new IllegalStateException("학적 상태를 바꿀 수 없는 상태입니다: " + accountStatus);
        }
        this.academicStatus = academicStatus;
    }

    /** 빠른 대전 한 판을 점수에 반영한다. 회원 행을 잠근 트랜잭션에서만 부른다. */
    public void applyRatedGame(int mmrDelta) {
        this.mmr += mmrDelta;
        this.ratedGames += 1;
    }

    /**
     * 정지한다. 해제할 때 돌려놓도록 지금 상태를 남긴다. 회원 행을 잠근 트랜잭션에서만 부른다.
     *
     * @return 이미 정지돼 있어 아무것도 바꾸지 않았으면 false
     */
    public boolean suspend() {
        if (accountStatus == AccountStatus.WITHDRAWN) {
            throw new IllegalStateException("탈퇴한 회원은 정지할 수 없습니다.");
        }
        if (accountStatus == AccountStatus.SUSPENDED) {
            return false;
        }
        this.statusBeforeSuspension = accountStatus;
        this.accountStatus = AccountStatus.SUSPENDED;
        return true;
    }

    /** 정지를 푼다. 남긴 상태가 없으면(DB에서 직접 정지한 회원) 학교가 있을 때만 ACTIVE로 본다. */
    public void unsuspend() {
        if (accountStatus != AccountStatus.SUSPENDED) {
            throw new IllegalStateException("정지된 회원이 아닙니다: " + accountStatus);
        }
        AccountStatus fallback =
                university != null ? AccountStatus.ACTIVE : AccountStatus.PENDING_VERIFICATION;
        this.accountStatus = statusBeforeSuspension != null ? statusBeforeSuspension : fallback;
        this.statusBeforeSuspension = null;
    }

    /** 관리자가 부적절한 닉네임을 바꾼다. */
    public void resetNickname(String nickname) {
        if (accountStatus == AccountStatus.WITHDRAWN) {
            throw new IllegalStateException("탈퇴한 회원의 닉네임은 바꿀 수 없습니다.");
        }
        this.nickname = nickname;
    }

    /**
     * 탈퇴한다. 알아볼 수 있는 정보(이메일·비밀번호·닉네임·학교·학적 상태)를 지우고 WITHDRAWN이 된다. 행은 남는다: 대전 기록·신고·감사 로그가 참조한다.
     * 이메일과 닉네임은 유일 제약 때문에 값이 필요한데, 가입 형식(이메일의 @, 닉네임의 공백 없음)으로는 만들 수 없는 값이라 새 가입과 겹치지 않는다. 회원 행을 잠근
     * 트랜잭션에서만 부른다.
     */
    public void withdraw() {
        if (id == null) {
            throw new IllegalStateException("저장되지 않은 회원은 탈퇴할 수 없습니다.");
        }
        if (accountStatus == AccountStatus.WITHDRAWN) {
            throw new IllegalStateException("이미 탈퇴한 회원입니다.");
        }
        this.email = "withdrawn:" + id;
        this.nickname = "탈퇴한 회원 " + id;
        this.passwordHash = null;
        this.university = null;
        this.academicStatus = null;
        this.statusBeforeSuspension = null;
        this.accountStatus = AccountStatus.WITHDRAWN;
    }

    private void requireUnderReview() {
        if (accountStatus != AccountStatus.UNDER_REVIEW) {
            throw new IllegalStateException("심사 중인 회원이 아닙니다: " + accountStatus);
        }
    }
}
