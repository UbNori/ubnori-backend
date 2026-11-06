package com.ubnori.consent.dto;

import com.ubnori.consent.ConsentType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/**
 * 동의 저장 요청. 필수 동의 항목 전체를, 화면에 보여 준 버전 그대로 보낸다.
 *
 * @param items 동의한 문서와 버전
 */
public record ConsentRequest(@NotEmpty(message = "동의 항목을 보내 주세요.") List<@Valid Item> items) {

    public record Item(
            @NotNull(message = "동의 종류를 보내 주세요.") ConsentType type,
            @NotNull(message = "문서 버전을 보내 주세요.") String version) {}
}
