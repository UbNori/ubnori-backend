package com.ubnori.admin;

import com.ubnori.admin.dto.AdminVerificationDetail.DuplicateOf;
import com.ubnori.global.time.Times;
import com.ubnori.verification.VerificationDocument;
import com.ubnori.verification.VerificationDocumentRepository;
import com.ubnori.verification.VerificationRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * 한 신청의 증명서마다, 내용이 똑같은 파일(해시가 같은 파일)이 올라온 다른 신청을 찾는다. 같은 증명서를 여러 계정이 돌려 쓰는 대리 인증을 심사자가 알아차리게 하는
 * 경고용이고, 신청을 막지는 않는다. 보관 기간이 지나 파일을 파기한 문서도 해시가 남아 있어 함께 비교된다.
 */
@Component
@RequiredArgsConstructor
public class DuplicateDocumentFinder {

    /** 한 번에 읽을 중복 문서의 최대 개수. 같은 파일이 이보다 많이 쓰였어도 응답이 커지지 않는다(최신 것부터). */
    static final int MAX_DUPLICATES = 50;

    private final VerificationDocumentRepository documentRepository;

    /**
     * 문서 번호별 중복 목록. 같은 신청 안의 다른 문서와는 비교하지 않고(한 신청에 같은 파일을 두 번 붙인 것은 대리 인증이 아니다), 해시가 없는 문서는 비교할 수
     * 없어 건너뛴다. 쿼리는 한 번만 나간다.
     */
    public Map<Long, List<DuplicateOf>> find(
            VerificationRequest request, List<VerificationDocument> documents) {
        List<String> hashes =
                documents.stream()
                        .map(VerificationDocument::getSha256)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
        if (hashes.isEmpty()) {
            return Map.of();
        }
        List<VerificationDocument> sameFiles =
                documentRepository.findSameFileInOtherRequests(
                        hashes, request.getId(), PageRequest.ofSize(MAX_DUPLICATES));

        Map<String, List<DuplicateOf>> byHash = new HashMap<>();
        for (VerificationDocument other : sameFiles) {
            VerificationRequest otherRequest = other.getVerificationRequest();
            byHash.computeIfAbsent(other.getSha256(), h -> new ArrayList<>())
                    .add(
                            new DuplicateOf(
                                    otherRequest.getId(),
                                    other.getId(),
                                    otherRequest.getUser().getId(),
                                    otherRequest.getUser().getNickname(),
                                    otherRequest.getStatus(),
                                    Times.toInstant(otherRequest.getCreatedAt()),
                                    otherRequest
                                            .getUser()
                                            .getId()
                                            .equals(request.getUser().getId())));
        }
        Map<Long, List<DuplicateOf>> byDocument = new HashMap<>();
        for (VerificationDocument document : documents) {
            if (document.getSha256() != null && byHash.containsKey(document.getSha256())) {
                byDocument.put(document.getId(), byHash.get(document.getSha256()));
            }
        }
        return byDocument;
    }
}
