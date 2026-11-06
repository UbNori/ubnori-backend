package com.ubnori.consent;

import com.ubnori.consent.dto.ConsentRequest;
import com.ubnori.consent.dto.ConsentStatusResponse;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.time.Times;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ConsentService {

    private final UserConsentRepository consentRepository;

    /** 동의 현황: 필수 문서마다 현재 버전과 동의 여부. */
    @Transactional(readOnly = true)
    public ConsentStatusResponse status(Long userId) {
        Map<ConsentType, UserConsent> agreed = currentAgreements(userId);
        List<ConsentStatusResponse.Item> items =
                ConsentPolicy.CURRENT_VERSIONS.entrySet().stream()
                        .map(
                                e -> {
                                    UserConsent consent = agreed.get(e.getKey());
                                    return new ConsentStatusResponse.Item(
                                            e.getKey(),
                                            e.getValue(),
                                            consent != null,
                                            consent == null
                                                    ? null
                                                    : Times.toInstant(consent.getConsentedAt()));
                                })
                        .toList();
        return new ConsentStatusResponse(
                items.stream().allMatch(ConsentStatusResponse.Item::agreed), items);
    }

    /**
     * 필수 동의를 저장한다. 필수 문서 전체를 현재 버전으로 보내야 하며, 하나라도 빠지거나 버전이 다르면 아무것도 저장하지 않고 거절한다. 이미 동의한 항목을 다시 보내도
     * 안전하다(처음 동의 시각이 남는다).
     */
    @Transactional
    public ConsentStatusResponse agree(Long userId, ConsentRequest request) {
        Map<ConsentType, String> sent = new EnumMap<>(ConsentType.class);
        for (ConsentRequest.Item item : request.items()) {
            if (sent.put(item.type(), item.version()) != null) {
                throw new BusinessException(ConsentErrorCode.INVALID_CONSENT);
            }
        }
        if (!sent.equals(ConsentPolicy.CURRENT_VERSIONS)) {
            throw new BusinessException(ConsentErrorCode.INVALID_CONSENT);
        }
        LocalDateTime now = Times.now();
        sent.forEach(
                (type, version) ->
                        consentRepository.insertIfAbsent(userId, type.name(), version, now));
        return status(userId);
    }

    /** 필수 동의를 현재 버전으로 모두 마쳤는지 확인한다. 아니면 CONSENT_REQUIRED. */
    @Transactional(readOnly = true)
    public void requireAllAgreed(Long userId) {
        if (currentAgreements(userId).size() != ConsentPolicy.CURRENT_VERSIONS.size()) {
            throw new BusinessException(ConsentErrorCode.CONSENT_REQUIRED);
        }
    }

    /** 회원이 현재 버전에 동의한 기록(종류별). 옛 버전 동의는 포함하지 않는다. */
    private Map<ConsentType, UserConsent> currentAgreements(Long userId) {
        Map<ConsentType, UserConsent> agreed = new EnumMap<>(ConsentType.class);
        for (UserConsent consent : consentRepository.findByUserId(userId)) {
            if (consent.getVersion()
                    .equals(ConsentPolicy.CURRENT_VERSIONS.get(consent.getType()))) {
                agreed.put(consent.getType(), consent);
            }
        }
        return agreed;
    }
}
