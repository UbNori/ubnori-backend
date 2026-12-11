package com.ubnori.ranking;

import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 시즌 조회와 생성. 시즌은 분기이고, 그 분기의 첫 판이 저장될 때 만든다. */
@Service
@RequiredArgsConstructor
public class Seasons {

    private final SeasonRepository seasons;

    /** 그 시각의 시즌. 읽기만 하고 만들지 않는다. */
    @Transactional(readOnly = true)
    public Optional<Season> find(LocalDateTime seoulTime) {
        return seasons.findContaining(seoulTime);
    }

    /**
     * 그 시각의 시즌. 없으면 그 분기를 만든다. 여러 곳에서 동시에 불러도 시즌 행은 하나다.
     *
     * <p>없는 범위를 잠금 읽기로 먼저 읽으면 동시에 들어온 호출들이 서로의 빈 범위 잠금에 막혀 insert가 교착한다. 그래서 일반 읽기로 먼저 보고, 없을 때만
     * insert한 뒤 (이제는 행이 있으니) 잠금 읽기로 가장 최근 값을 읽는다.
     */
    @Transactional
    public Season at(LocalDateTime seoulTime) {
        return seasons.findContaining(seoulTime)
                .orElseGet(
                        () -> {
                            Periods.Quarter quarter = Periods.quarterOf(seoulTime);
                            seasons.insertIfAbsent(
                                    quarter.name(), quarter.startsAt(), quarter.endsAt());
                            return seasons.lockContaining(seoulTime).orElseThrow();
                        });
    }
}
