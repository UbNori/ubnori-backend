package com.ubnori.verification;

import java.util.Map;

/** 증명서 업로드 정책. 올릴 수 있는 파일의 종류와 크기. 바꾸면 서비스 약관·안내 문구도 함께 고친다. */
public final class UploadPolicy {

    /** 파일 최대 크기(10MB). */
    public static final long MAX_SIZE_BYTES = 10L * 1024 * 1024;

    /** 허용하는 Content-Type 전체와 그에 맞는 확장자. */
    static final Map<String, String> EXTENSIONS =
            Map.of("application/pdf", "pdf", "image/jpeg", "jpg", "image/png", "png");

    /** 요청 검증용 패턴. EXTENSIONS의 키와 같아야 한다. */
    public static final String CONTENT_TYPE_PATTERN = "application/pdf|image/jpeg|image/png";

    private UploadPolicy() {}

    /** 확장자에 맞는 Content-Type. 정책에 없는 확장자면 null. */
    public static String contentTypeOf(String extension) {
        return EXTENSIONS.entrySet().stream()
                .filter(e -> e.getValue().equals(extension))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse(null);
    }
}
