package com.ubnori.consent.dto;

import com.ubnori.consent.ConsentType;
import java.time.Instant;
import java.util.List;

/**
 * 동의 현황. 필수 문서마다 현재 버전과, 회원이 그 버전에 동의했는지(했다면 언제)를 담는다.
 *
 * @param allAgreed 필수 동의를 모두 현재 버전으로 마쳤는지
 */
public record ConsentStatusResponse(boolean allAgreed, List<Item> items) {

    public record Item(ConsentType type, String version, boolean agreed, Instant agreedAt) {}
}
