package com.ubnori.consent;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * 동의 문서의 현재 버전. 문서를 고쳐 다시 동의를 받아야 할 때 해당 문서의 버전을 올리면, 새 버전에 동의하지 않은 회원은 학적 인증을 신청하기 전에 다시 동의해야 한다.
 * 버전은 서버가 정하고, 클라이언트는 화면에 보여 준 버전을 그대로 돌려보낸다(다르면 거절해 '옛 화면에서 동의'를 막는다). 동의 종류는 모두 필수다.
 */
public final class ConsentPolicy {

    /** 종류별 현재 버전. {@link ConsentType} 선언 순서대로 돈다. */
    public static final Map<ConsentType, String> CURRENT_VERSIONS = currentVersions();

    private ConsentPolicy() {}

    private static Map<ConsentType, String> currentVersions() {
        Map<ConsentType, String> versions = new EnumMap<>(ConsentType.class);
        versions.put(ConsentType.TERMS_OF_SERVICE, "2026-11-06");
        versions.put(ConsentType.PRIVACY_POLICY, "2026-11-06");
        versions.put(ConsentType.DOCUMENT_COLLECTION, "2026-11-06");
        return Collections.unmodifiableMap(versions);
    }
}
