package com.ubnori.verification.dto;

import java.time.Instant;
import java.util.Map;

/**
 * 파일 업로드용 서명된 URL.
 *
 * @param uploadUrl 이 주소로 PUT 요청을 보내 파일을 올린다.
 * @param key 올린 파일의 저장 키. 인증 신청 때 이 값을 서버에 알려 준다.
 * @param expiresAt 이 시각이 지나면 URL을 쓸 수 없다.
 * @param headers PUT 요청에 그대로 실어야 하는 헤더. 다르면 S3가 거절한다. (Content-Length는 브라우저가 파일 크기로 자동으로 붙인다.)
 */
public record UploadUrlResponse(
        String uploadUrl, String key, Instant expiresAt, Map<String, String> headers) {}
