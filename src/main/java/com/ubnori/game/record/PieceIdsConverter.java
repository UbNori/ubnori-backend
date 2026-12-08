package com.ubnori.game.record;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** 말 번호 목록을 {@code "0,1"} 문자열로 저장한다. 빈 목록은 null이다. */
@Converter
class PieceIdsConverter implements AttributeConverter<List<Integer>, String> {

    @Override
    public String convertToDatabaseColumn(List<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            return null;
        }
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    @Override
    public List<Integer> convertToEntityAttribute(String column) {
        if (column == null) {
            return List.of();
        }
        return Arrays.stream(column.split(",")).map(Integer::valueOf).toList();
    }
}
