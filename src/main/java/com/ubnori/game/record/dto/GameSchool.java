package com.ubnori.game.record.dto;

import com.ubnori.university.University;

/** 판을 둘 때의 학교. {@code symbolUrl}은 심볼이 없거나 차단한 학교면 null이다. */
public record GameSchool(
        Long id, String name, String shortName, String primaryColor, String symbolUrl) {

    /** 학교가 없으면 null. */
    public static GameSchool from(University university) {
        if (university == null) {
            return null;
        }
        return new GameSchool(
                university.getId(),
                university.getName(),
                university.getShortName(),
                university.getPrimaryColor(),
                university.symbolUrl());
    }
}
