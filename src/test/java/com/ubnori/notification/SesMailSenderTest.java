package com.ubnori.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

/** SES 요청의 구성과 오류 분류를 확인한다. 실제 SES에는 연결하지 않는다(요청 내용만 본다). */
class SesMailSenderTest {

    private final SesV2Client ses = mock(SesV2Client.class);
    private final SesMailSender sender = new SesMailSender(ses, "no-reply@ubnori.example");
    private final MailMessage mail = new MailMessage("applicant@example.com", "[윱놀이] 제목", "한글 본문");

    @Test
    void 보내는_주소_받는_주소_제목_본문을_UTF8로_담아_보낸다() {
        sender.send(mail);

        ArgumentCaptor<SendEmailRequest> captor = ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(ses).sendEmail(captor.capture());
        SendEmailRequest request = captor.getValue();
        assertThat(request.fromEmailAddress()).isEqualTo("no-reply@ubnori.example");
        assertThat(request.destination().toAddresses()).containsExactly("applicant@example.com");
        assertThat(request.content().simple().subject().data()).isEqualTo("[윱놀이] 제목");
        assertThat(request.content().simple().subject().charset()).isEqualTo("UTF-8");
        assertThat(request.content().simple().body().text().data()).isEqualTo("한글 본문");
        assertThat(request.content().simple().body().text().charset()).isEqualTo("UTF-8");
        // 본문은 일반 텍스트로만 보낸다.
        assertThat(request.content().simple().body().html()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"400,false", "403,false", "404,false", "429,true", "500,true", "503,true"})
    void 서비스_오류는_상태_코드로_다시_보낼지를_나눈다(int status, boolean retryable) {
        when(ses.sendEmail(any(SendEmailRequest.class)))
                .thenThrow(AwsServiceException.builder().statusCode(status).message("거절").build());

        assertThatThrownBy(() -> sender.send(mail))
                .isInstanceOfSatisfying(
                        MailSendException.class,
                        e -> assertThat(e.isRetryable()).isEqualTo(retryable));
    }

    @Test
    void 연결_오류는_다시_보낸다() {
        when(ses.sendEmail(any(SendEmailRequest.class)))
                .thenThrow(SdkClientException.create("연결 실패"));

        assertThatThrownBy(() -> sender.send(mail))
                .isInstanceOfSatisfying(
                        MailSendException.class, e -> assertThat(e.isRetryable()).isTrue());
    }
}
