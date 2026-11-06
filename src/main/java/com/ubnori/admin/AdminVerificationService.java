package com.ubnori.admin;

import com.ubnori.admin.dto.AdminVerificationDetail;
import com.ubnori.admin.dto.AdminVerificationSummary;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.response.PageResponse;
import com.ubnori.verification.VerificationDocumentRepository;
import com.ubnori.verification.VerificationRequestRepository;
import com.ubnori.verification.VerificationStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminVerificationService {

    private final VerificationRequestRepository requestRepository;
    private final VerificationDocumentRepository documentRepository;
    private final DuplicateDocumentFinder duplicateFinder;

    /**
     * 신청 목록을 오래된 순으로 준다. 오래 기다린 신청부터 심사하도록 접수 시각 오름차순이고, 같은 시각이면 번호 순이라 페이지를 넘겨도 순서가 흔들리지 않는다. (상태,
     * 접수 시각) 인덱스를 탄다.
     */
    @Transactional(readOnly = true)
    public PageResponse<AdminVerificationSummary> list(
            VerificationStatus status, int page, int size) {
        return PageResponse.of(
                requestRepository.findByStatus(
                        status, PageRequest.of(page, size, Sort.by("createdAt", "id").ascending())),
                AdminVerificationSummary::from);
    }

    @Transactional(readOnly = true)
    public AdminVerificationDetail detail(Long id) {
        var request =
                requestRepository
                        .findDetailById(id)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                CommonErrorCode.NOT_FOUND, "신청을 찾을 수 없습니다."));
        var documents = documentRepository.findByVerificationRequestIdOrderByIdAsc(id);
        return AdminVerificationDetail.of(
                request, documents, duplicateFinder.find(request, documents));
    }
}
