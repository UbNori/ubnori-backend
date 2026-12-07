package com.ubnori.university;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.storage.StorageProperties;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** S3Mock이 흉내 내지 않는 저장소의 응답(권한에 따른 403, 장애)을 확인한다. */
class UniversitySymbolServiceTest {

    private final UniversityRepository universities = mock(UniversityRepository.class);
    private final S3Client s3 = mock(S3Client.class);
    private final UniversitySymbolService service =
            new UniversitySymbolService(
                    universities,
                    s3,
                    new StorageProperties(
                            "bucket",
                            "ap-northeast-2",
                            null,
                            null,
                            null,
                            Duration.ofMinutes(5),
                            Duration.ofMinutes(5)));

    @BeforeEach
    void schoolWithSymbol() {
        University university =
                University.builder()
                        .name("저장대학교")
                        .shortName("저장")
                        .primaryColor("#111111")
                        .active(true)
                        .build();
        university.changeSymbol("symbols/" + "a".repeat(64) + ".png");
        when(universities.findById(1L)).thenReturn(Optional.of(university));
    }

    private void storageAnswers(int status) {
        // when(...)을 다시 부르면 앞서 걸어 둔 예외가 나므로 doThrow로 건다.
        doThrow(S3Exception.builder().statusCode(status).build())
                .when(s3)
                .getObjectAsBytes(ArgumentMatchers.<Consumer<GetObjectRequest.Builder>>any());
    }

    /** AWS S3는 목록 권한(s3:ListBucket)이 없으면 없는 파일에 404가 아니라 403을 준다. */
    @Test
    void 파일이_없을_때의_403과_404는_SYMBOL_NOT_FOUND다() {
        for (int status : new int[] {403, 404}) {
            storageAnswers(status);

            assertThatThrownBy(() -> service.load(1L))
                    .as("S3 %d", status)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e ->
                                    assertThat(e.getErrorCode())
                                            .isEqualTo(UniversityErrorCode.SYMBOL_NOT_FOUND));
        }
    }

    @Test
    void 저장소_장애는_없는_것으로_바꾸지_않는다() {
        storageAnswers(503);

        assertThatThrownBy(() -> service.load(1L)).isInstanceOf(S3Exception.class);
    }
}
