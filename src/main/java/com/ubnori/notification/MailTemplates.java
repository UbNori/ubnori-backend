package com.ubnori.notification;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 메일 본문 템플릿. {@code resources/mail/}의 텍스트 파일에서 읽고, {@code {{이름}}} 자리를 값으로 바꾼다. 문구는 파일만 고치면 된다. 값이
 * 빠진 자리가 있으면 조용히 비워 두지 않고 오류를 낸다(빈 칸이 그대로 나간 메일을 막기 위해).
 */
@Component
public class MailTemplates {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");

    public String render(String templateName, Map<String, String> values) {
        String template = load(templateName);
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = values.get(key);
            if (value == null) {
                throw new IllegalStateException(
                        "템플릿 '" + templateName + "'의 {{" + key + "}} 값이 없습니다.");
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private String load(String templateName) {
        try (var in = new ClassPathResource("mail/" + templateName).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("메일 템플릿을 읽을 수 없습니다: " + templateName, e);
        }
    }
}
