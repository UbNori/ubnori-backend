package com.ubnori.university;

import java.nio.file.Path;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 운영자가 한 번 실행하는 심볼 가져오기. {@code --ubnori.symbols.import-dir=<폴더>}를 주고 서버를 띄우면 시작할 때 올린다. 설정이 없으면
 * 아무것도 하지 않는다.
 */
@Slf4j
@Component
@ConditionalOnProperty("ubnori.symbols.import-dir")
class SymbolImportRunner implements ApplicationRunner {

    private final SymbolImporter importer;
    private final Path dir;

    SymbolImportRunner(SymbolImporter importer, @Value("${ubnori.symbols.import-dir}") Path dir) {
        this.importer = importer;
        this.dir = dir;
    }

    @Override
    public void run(ApplicationArguments args) {
        SymbolImporter.Report report = importer.importFrom(dir);
        log.info(
                "학교 심볼 가져오기: 올림 {}, 그대로 {}, 차단한 학교 {}, 없는 학교 이름 {}, 거절한 파일 {}",
                report.updated(),
                report.unchanged(),
                report.blocked(),
                report.unknown(),
                report.rejected());
    }
}
