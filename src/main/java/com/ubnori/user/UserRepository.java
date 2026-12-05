package com.ubnori.user;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

    boolean existsByEmail(String email);

    boolean existsByNickname(String nickname);

    Optional<User> findByEmail(String email);

    Optional<AccountAuthInfo> findAuthInfoById(Long id);

    /** 상태를 확인하고 바꾸는 동안 다른 요청이 같은 회원을 바꾸지 못하게 행을 잠그고 읽는다. 트랜잭션 안에서 써야 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);

    /** 학교까지 함께 읽는다(트랜잭션 밖에서도 학교를 쓸 수 있다). 매칭이 상대 정보를 만들 때 쓴다. */
    @EntityGraph(attributePaths = "university")
    @Query("select u from User u where u.id in :ids")
    List<User> findAllWithUniversityByIdIn(@Param("ids") Collection<Long> ids);
}
