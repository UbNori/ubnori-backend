package com.ubnori.university;

import com.ubnori.university.dto.UniversityResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UniversityService {

    /** 참여 학교가 이보다 많아지면 페이지 처리를 도입한다. */
    static final int MAX_RESULTS = 100;

    private final UniversityRepository universityRepository;
    private final MascotRepository mascotRepository;

    /** 활성 학교를 이름순으로 돌려준다. 검색어가 있으면 이름이나 약칭에 들어간 학교만. */
    @Transactional(readOnly = true)
    public List<UniversityResponse> search(String query) {
        Pageable limit = PageRequest.ofSize(MAX_RESULTS);
        String keyword = query == null ? "" : query.strip();
        List<University> universities =
                keyword.isEmpty()
                        ? universityRepository.findByActiveTrueOrderByNameAsc(limit)
                        : universityRepository.search(keyword, limit);
        if (universities.isEmpty()) {
            return List.of();
        }

        // 학교마다 조회하지 않고 한 번에 가져온다. 학교당 마스코트가 여러 개(스킨)여도 가장 먼저 등록된 것을 기본으로 쓴다.
        Map<Long, Mascot> mascotByUniversity = new HashMap<>();
        mascotRepository
                .findByUniversityIdInOrderByIdAsc(
                        universities.stream().map(University::getId).toList())
                .forEach(m -> mascotByUniversity.putIfAbsent(m.getUniversity().getId(), m));

        return universities.stream()
                .map(u -> UniversityResponse.of(u, mascotByUniversity.get(u.getId())))
                .toList();
    }
}
