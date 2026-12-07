package com.ubnori.university;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UniversityRepository extends JpaRepository<University, Long> {

    List<University> findByActiveTrueOrderByNameAsc(Pageable pageable);

    Optional<University> findByName(String name);

    /**
     * 이름이나 약칭에 검색어가 들어간 활성 학교. 검색어의 %, _ 가 와일드카드로 해석되면 아무 글자로 전부 검색되므로, 스프링 데이터의 escape()로 문자 그대로
     * 찾는다.
     */
    @Query(
            "select u from University u where u.active = true "
                    + "and (u.name like %?#{escape([0])}% escape ?#{escapeCharacter()} "
                    + "or u.shortName like %?#{escape([0])}% escape ?#{escapeCharacter()}) "
                    + "order by u.name asc")
    List<University> search(String query, Pageable pageable);
}
