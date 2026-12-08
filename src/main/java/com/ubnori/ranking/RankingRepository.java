package com.ubnori.ranking;

import com.ubnori.user.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 랭킹 조회. 대상은 ACTIVE이고 MMR에 반영한 판이 하나 이상인 회원이다. {@code universityId}가 null이면 전체, 아니면 그 학교만 본다. */
interface RankingRepository extends Repository<User, Long> {

    String RANKED =
            " u.accountStatus = com.ubnori.user.AccountStatus.ACTIVE and u.ratedGames >= 1"
                    + " and (:universityId is null or u.university.id = :universityId)";

    /** MMR 높은 순. 동점은 회원 번호 순이라 페이지가 겹치거나 빠지지 않는다. */
    @Query(
            value =
                    "select u from User u left join fetch u.university where"
                            + RANKED
                            + " order by u.mmr desc, u.id asc",
            countQuery = "select count(u) from User u where" + RANKED)
    Page<User> findRanked(@Param("universityId") Long universityId, Pageable pageable);

    /** 이 점수보다 높은 대상의 수. 여기에 1을 더하면 그 점수의 순위다. */
    @Query("select count(u) from User u where u.mmr > :mmr and" + RANKED)
    long countAbove(@Param("universityId") Long universityId, @Param("mmr") int mmr);
}
