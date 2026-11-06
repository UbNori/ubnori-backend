package com.ubnori.auth.mfa;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AdminTotpRepository extends JpaRepository<AdminTotp, Long> {

    /** 2단계 인증 등록을 마친 관리자인지. */
    boolean existsByUserIdAndEnabledAtIsNotNull(Long userId);

    /**
     * 마지막으로 쓴 시간 단위를 앞으로 옮긴다. 이미 같거나 더 뒤의 단위를 썼으면 바뀌지 않고 0을 돌려준다. 같은 코드를 두 번 쓰는 것(가로채서 다시 보내기)을 막는
     * 장치이고, 한 번의 UPDATE라 동시에 같은 코드로 두 번 요청해도 한쪽만 1을 받는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            "update AdminTotp t set t.lastUsedStep = :step where t.userId = :userId"
                    + " and (t.lastUsedStep is null or t.lastUsedStep < :step)")
    int advanceStep(@Param("userId") Long userId, @Param("step") long step);
}
