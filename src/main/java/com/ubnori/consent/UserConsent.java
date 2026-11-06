package com.ubnori.consent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 회원이 어떤 문서의 어떤 버전에 동의한 기록 한 건. 쌓기만 하고 고치지 않는다. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserConsent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "consent_type", nullable = false, length = 30)
    private ConsentType type;

    @Column(nullable = false, length = 20)
    private String version;

    @Column(nullable = false)
    private LocalDateTime consentedAt;

    @Builder
    private UserConsent(Long userId, ConsentType type, String version, LocalDateTime consentedAt) {
        this.userId = userId;
        this.type = type;
        this.version = version;
        this.consentedAt = consentedAt;
    }
}
