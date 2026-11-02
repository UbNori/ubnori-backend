package com.ubnori.university;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MascotRepository extends JpaRepository<Mascot, Long> {

    List<Mascot> findByUniversityIdInOrderByIdAsc(Collection<Long> universityIds);
}
