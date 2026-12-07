package com.ubnori.university;

import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.storage.StorageProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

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
                        .map(University::getSymbolKey)
                        .orElseThrow(
                                () -> new BusinessException(UniversityErrorCode.SYMBOL_NOT_FOUND));
        try {
            return s3.getObjectAsBytes(r -> r.bucket(storage.bucket()).key(key)).asByteArray();
        } catch (NoSuchKeyException e) {
            log.warn("심볼 키는 있는데 저장소에 파일이 없다: university={}, key={}", universityId, key);
            throw new BusinessException(UniversityErrorCode.SYMBOL_NOT_FOUND);
        }
    }
}
