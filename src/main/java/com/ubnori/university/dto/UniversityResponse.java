package com.ubnori.university.dto;

import com.ubnori.university.Mascot;
import com.ubnori.university.University;

/** 학교 한 곳. symbolUrl·mascot은 아직 등록되지 않았으면 null이다. 학교 이메일 도메인은 내보내지 않는다. */
public record UniversityResponse(
        Long id,
        String name,
        String shortName,
        String primaryColor,
        String symbolUrl,
        MascotResponse mascot) {

    public static UniversityResponse of(University university, Mascot mascot) {
        return new UniversityResponse(
                university.getId(),
                university.getName(),
                university.getShortName(),
                university.getPrimaryColor(),
                university.symbolUrl(),
                mascot == null ? null : MascotResponse.from(mascot));
    }
}
