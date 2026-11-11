package com.ubnori.game.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 규칙 엔진은 프레임워크(Spring, JPA, Jackson 등)에 의존하지 않는 순수 Java여야 한다. 엔진 소스의 import가 표준 라이브러리와 엔진 패키지뿐인지
 * 확인해, 누군가 편의로 프레임워크를 끌어오는 것을 막는다.
 */
class EnginePurityTest {

    private static final Path ENGINE_SOURCES = Path.of("src/main/java/com/ubnori/game/engine");

    @Test
    void 엔진_소스는_표준_라이브러리와_엔진_패키지만_가져온다() throws IOException {
        List<Path> sources;
        try (Stream<Path> files = Files.walk(ENGINE_SOURCES)) {
            sources = files.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(sources).as("엔진 소스를 찾지 못했다").isNotEmpty();

        for (Path source : sources) {
            List<String> imports =
                    Files.readAllLines(source).stream()
                            .map(String::trim)
                            .filter(line -> line.startsWith("import "))
                            .map(line -> line.replaceFirst("^import (static )?", ""))
                            .toList();
            assertThat(imports)
                    .as("%s의 import", source.getFileName())
                    .allSatisfy(
                            name ->
                                    assertThat(name)
                                            .matches(
                                                    "java\\.(util|time|math|security|text)\\..*|com\\.ubnori\\.game\\.engine\\..*"));
        }
    }
}
