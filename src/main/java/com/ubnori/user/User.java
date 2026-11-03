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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(nullable = false)
    private int mmr;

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
}
