package com.ubnori.verification;

import com.ubnori.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 신청에 붙은 증명서 파일 한 개. 파일 자체는 S3에 있고 여기에는 키와 해시, 파기 일정만 둔다. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VerificationDocument extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "verification_request_id", nullable = false)
    private VerificationRequest verificationRequest;

    @Column(name = "s3_key", nullable = false, length = 500)
    private String s3Key;

    /** 파일 해시(소문자 16진수 64자). 중복 증명서 탐지에 쓴다. */
    @Column(length = 64, columnDefinition = "CHAR(64)")
    private String sha256;

    /** 파기 예정 시각. 심사가 끝나면 정해진다. */
    private LocalDateTime purgeAt;

    /** 실제로 파기한 시각. null이면 아직 파기하지 않았다. */
    private LocalDateTime purgedAt;

    @Builder
    private VerificationDocument(
            VerificationRequest verificationRequest, String s3Key, String sha256) {
        this.verificationRequest = verificationRequest;
        this.s3Key = s3Key;
        this.sha256 = sha256;
    }

    /** 파일 키의 확장자로 알아낸 종류. 키는 업로드 URL을 발급할 때 종류에 맞는 확장자로 만든다. */
    public String contentType() {
        String extension = s3Key.substring(s3Key.lastIndexOf('.') + 1);
        return UploadPolicy.contentTypeOf(extension);
    }

    /** 파기 시각을 정한다. 심사가 끝나면 그날부터 보관 기간 뒤로 잡는다. */
    public void schedulePurge(LocalDateTime at) {
        this.purgeAt = at;
    }

    /**
     * 회원이 탈퇴해 이 문서를 더 보관하지 않는다. 해시를 지우고, 아직 지우지 않은 파일이면 파기 시각을 지금으로 당겨 파기 배치가 바로 집게 한다. 이미 지운 문서의
     * 파기 시각은 그대로 둔다.
     */
    public void forget(LocalDateTime now) {
        this.sha256 = null;
        if (purgedAt == null) {
            this.purgeAt = now;
        }
    }

    /** 원본 파일을 지웠다고 기록한다. 키·해시·파기 예정 시각은 남긴다(중복 증명서 탐지에 쓴다). */
    public void markPurged(LocalDateTime at) {
        this.purgedAt = at;
    }
}
