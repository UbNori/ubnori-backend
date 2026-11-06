package com.ubnori.auth.mfa;

import com.ubnori.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 관리자의 TOTP 등록 정보. 등록을 시작하면 비밀키만 저장되고, 앱이 만든 코드를 한 번 확인해야 켜진다. */
@Getter
@Entity
@Table(name = "admin_totp")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminTotp extends BaseTimeEntity {

    @Id
    @Column(name = "user_id")
    private Long userId;

    /** 암호화한 비밀키({@link TotpSecretCipher}). */
    @Column(nullable = false, length = 200)
    private String secretEncrypted;

    /** 등록을 마친 시각. null이면 아직 코드를 확인하지 않은 진행 중 등록이다. */
    private LocalDateTime enabledAt;

    private Long lastUsedStep;

    public static AdminTotp pending(Long userId, String secretEncrypted) {
        AdminTotp totp = new AdminTotp();
        totp.userId = userId;
        totp.secretEncrypted = secretEncrypted;
        return totp;
    }

    public boolean isEnabled() {
        return enabledAt != null;
    }

    /** 등록이 끝나기 전에만 비밀키를 새로 받을 수 있다(등록을 다시 시작). 이미 켜진 뒤에는 바꿀 수 없다. */
    public void replaceSecret(String secretEncrypted) {
        if (isEnabled()) {
            throw new IllegalStateException("이미 등록을 마친 2단계 인증입니다.");
        }
        this.secretEncrypted = secretEncrypted;
        this.lastUsedStep = null;
    }

    public void enable(LocalDateTime at) {
        this.enabledAt = at;
    }
}
