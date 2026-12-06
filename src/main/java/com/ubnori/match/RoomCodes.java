package com.ubnori.match;

import java.util.Locale;
import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * 친선전 초대 코드를 만들고, 사람이 입력한 코드를 가다듬는다.
 *
 * <p>글자는 사람이 읽고 옮겨 적기 쉽게 헷갈리는 {@code 0 O 1 I L}을 뺀 대문자와 숫자 31자다. 입력은 앞뒤 공백을 자르고 대문자로 바꿔 쓰고, 길이나 글자가
 * 틀리면 예외 없이 "없는 코드"로 본다(어떤 입력도 500이 되지 않게).
 */
final class RoomCodes {

    static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    private RoomCodes() {}

    /** 난수가 정한 글자로 {@code length}자를 만든다. 운영에서는 안전한 난수를 넘긴다. */
    static String generate(RandomGenerator random, int length) {
        StringBuilder code = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /**
     * 입력을 코드로 가다듬는다.
     *
     * @return 길이와 글자가 맞으면 대문자 코드, 아니면(널 포함) 비어 있다
     */
    static Optional<String> normalize(String raw, int length) {
        if (raw == null) {
            return Optional.empty();
        }
        String trimmed = raw.strip();
        if (trimmed.length() != length) {
            return Optional.empty(); // 긴 입력은 대문자로 바꾸기 전에 버린다
        }
        String code = trimmed.toUpperCase(Locale.ROOT);
        for (int i = 0; i < code.length(); i++) {
            if (ALPHABET.indexOf(code.charAt(i)) < 0) {
                return Optional.empty();
            }
        }
        return Optional.of(code);
    }
}
