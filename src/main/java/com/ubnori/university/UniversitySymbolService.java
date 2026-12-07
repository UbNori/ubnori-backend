package com.ubnori.university;

import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.storage.StorageProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** 저장소에 있는 학교 심볼 이미지를 읽는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class UniversitySymbolService {

    private final UniversityRepository universityRepository;
    private final S3Client s3;
    private final StorageProperties storage;

    /** 이 학교의 심볼 PNG. 저장소를 읽는 동안 DB 연결을 잡고 있지 않도록 트랜잭션으로 묶지 않는다. */
    public byte[] load(long universityId) {
        String key =
                universityRepository
                        .findById(universityId)
                        .map(University::shownSymbolKey)
                        .orElseThrow(
                                () -> new BusinessException(UniversityErrorCode.SYMBOL_NOT_FOUND));
        try {
            return s3.getObjectAsBytes(r -> r.bucket(storage.bucket()).key(key)).asByteArray();
        } catch (S3Exception e) {
            // 목록 권한(s3:ListBucket)이 없으면 S3는 없는 파일에 404가 아니라 403을 준다.
            if (e.statusCode() != 404 && e.statusCode() != 403) {
                throw e;
            }
            // 403은 읽기 권한 자체가 빠진 것일 수도 있으므로 상태를 함께 남긴다.
            log.warn(
                    "심볼 키는 있는데 저장소에서 읽지 못했다: university={}, key={}, status={}",
                    universityId,
                    key,
                    e.statusCode());
            throw new BusinessException(UniversityErrorCode.SYMBOL_NOT_FOUND);
        }
    }
}
