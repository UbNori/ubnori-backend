package com.ubnori.university;

import com.ubnori.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class University extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 30)
    private String shortName;

    /** 학교 이메일 도메인 (예: ac.kr 인증용). */
    @Column(length = 100)
    private String domain;

    /** #RRGGBB 형식의 학교 대표 색. */
    @Column(nullable = false, length = 7)
    private String primaryColor;

    @Column(nullable = false)
    private boolean active;

    /** 저장소의 심볼 객체 키(symbols/{SHA-256}.png). 심볼이 없으면 null. */
    @Column(length = 100)
    private String symbolKey;

    /** 학교가 심볼 사용 중단을 요청했다. 키가 있어도 보여 주지 않고, 가져오기도 건너뛴다. 지금은 DB에서 직접 켠다. */
    @Column(nullable = false)
    private boolean symbolBlocked;

    @Builder
    private University(
            String name, String shortName, String domain, String primaryColor, boolean active) {
        this.name = name;
        this.shortName = shortName;
        this.domain = domain;
        this.primaryColor = primaryColor;
        this.active = active;
    }

    /** 심볼 객체를 바꾼다. null이면 심볼이 없는 학교가 된다. */
    public void changeSymbol(String key) {
        this.symbolKey = key;
    }

    /** 보여 줄 수 있는 심볼의 객체 키. 심볼이 없거나 차단했으면 null. */
    public String shownSymbolKey() {
        return symbolBlocked ? null : symbolKey;
    }

    /** 심볼 이미지 주소. 내용이 바뀌면 주소도 바뀌어 캐시가 새로 받는다. 보여 줄 심볼이 없으면 null. */
    public String symbolUrl() {
        if (shownSymbolKey() == null) {
            return null;
        }
        String hash = symbolKey.substring(symbolKey.indexOf('/') + 1);
        return "/api/universities/%d/symbol?v=%s".formatted(id, hash.substring(0, 12));
    }
}
