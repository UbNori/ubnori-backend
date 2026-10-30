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

    @Builder
    private University(
            String name, String shortName, String domain, String primaryColor, boolean active) {
        this.name = name;
        this.shortName = shortName;
        this.domain = domain;
        this.primaryColor = primaryColor;
        this.active = active;
    }
}
