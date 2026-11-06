package com.ubnori.notification;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.exception.SdkServiceException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Body;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.Destination;
import software.amazon.awssdk.services.sesv2.model.EmailContent;
import software.amazon.awssdk.services.sesv2.model.Message;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

/** AWS SES로 보낸다. */
public class SesMailSender implements MailSender, AutoCloseable {

    private static final String UTF8 = "UTF-8";

    private final SesV2Client ses;
    private final String from;

    public SesMailSender(SesV2Client ses, String from) {
        this.ses = ses;
        this.from = from;
    }

    @Override
    public void send(MailMessage message) {
        SendEmailRequest request =
                SendEmailRequest.builder()
                        .fromEmailAddress(from)
                        .destination(Destination.builder().toAddresses(message.to()).build())
                        .content(
                                EmailContent.builder()
                                        .simple(
                                                Message.builder()
                                                        .subject(utf8(message.subject()))
                                                        .body(
                                                                Body.builder()
                                                                        .text(utf8(message.body()))
                                                                        .build())
                                                        .build())
                                        .build())
                        .build();
        try {
            ses.sendEmail(request);
        } catch (SdkServiceException e) {
            // 요청 자체가 잘못된 경우(주소 거절, 인증되지 않은 보내는 주소 등 4xx)는 다시 보내도 같다. 속도 제한(429)과 서버 오류(5xx)만 재시도한다.
            boolean retryable = e.statusCode() >= 500 || e.statusCode() == 429;
            throw new MailSendException("SES가 메일을 받지 않았습니다(" + e.statusCode() + ")", e, retryable);
        } catch (SdkClientException e) {
            throw new MailSendException("SES에 연결하지 못했습니다", e, true);
        } catch (SdkException e) {
            throw new MailSendException("SES 발송 중 오류가 났습니다", e, false);
        }
    }

    /** 서버가 내려갈 때 스프링이 불러 SES 연결을 닫는다. */
    @Override
    public void close() {
        ses.close();
    }

    private static Content utf8(String text) {
        return Content.builder().data(text).charset(UTF8).build();
    }
}
