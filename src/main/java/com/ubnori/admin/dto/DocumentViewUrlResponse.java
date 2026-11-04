package com.ubnori.admin.dto;

import java.time.Instant;

/**
 * 증명서를 볼 수 있는 임시 링크.
 *
 * @param url 이 주소로 GET 요청을 보내면 파일이 열린다. 만료되면 다시 발급받는다(발급할 때마다 열람 기록이 남는다).
 * @param contentType 파일 종류(application/pdf, image/jpeg, image/png)
 */
public record DocumentViewUrlResponse(String url, String contentType, Instant expiresAt) {}
