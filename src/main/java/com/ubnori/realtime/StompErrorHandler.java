package com.ubnori.realtime;

import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.global.exception.ErrorCode;
import com.ubnori.global.response.ApiResponse;
import java.nio.charset.StandardCharsets;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompConversionException;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;
import tools.jackson.databind.ObjectMapper;

/**
 * 클라이언트 프레임 처리에 실패했을 때 보내는 ERROR 프레임을 만든다. {@code message} 헤더는 에러 코드(HTTP 응답의 {@code code}와 같은
 * 문자열), 본문은 같은 공통 응답 형식(JSON)이다. 스프링이 ERROR 프레임을 보내면 연결도 닫는다.
 *
 * <p>스프링의 기본 처리기는 예외 메시지를 그대로 헤더에 담는데, 내부 문구가 새거나 입력값이 섞일 수 있어 쓰지 않는다. 모르는 예외는 일반 코드로 바꾸고 원인 종류만
 * 로그에 남긴다.
 */
@Slf4j
@Component
class StompErrorHandler extends StompSubProtocolErrorHandler {

    private final ObjectMapper objectMapper;

    StompErrorHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Message<byte[]> handleClientMessageProcessingError(
            Message<byte[]> clientMessage, Throwable ex) {
        ErrorCode code = classify(clientMessage, ex);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
        accessor.setMessage(code.code());
        accessor.setContentType(new MimeType("application", "json", StandardCharsets.UTF_8));
        if (clientMessage != null) {
            StompHeaderAccessor client =
                    MessageHeaderAccessor.getAccessor(clientMessage, StompHeaderAccessor.class);
            if (client != null && client.getReceipt() != null) {
                accessor.setReceiptId(client.getReceipt());
            }
        }
        accessor.setLeaveMutable(true);
        byte[] body = objectMapper.writeValueAsBytes(ApiResponse.fail(code));
        return MessageBuilder.createMessage(body, accessor.getMessageHeaders());
    }

    private ErrorCode classify(Message<byte[]> clientMessage, Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof StompRejectedException rejected) {
                return rejected.errorCode();
            }
            if (t instanceof BusinessException business) {
                return business.getErrorCode();
            }
        }
        StompCommand command = commandOf(clientMessage);
        if (ex instanceof IllegalStateException) {
            // 스프링이 먼저 거절하는 두 경우: CONNECT를 거치지 않은 연결의 프레임("Unknown session")과 두 번째 CONNECT.
            if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
                return CommonErrorCode.FORBIDDEN;
            }
            if (ex.getMessage() != null && ex.getMessage().startsWith("Unknown session")) {
                return CommonErrorCode.UNAUTHORIZED;
            }
        }
        if (ex instanceof StompConversionException) {
            return CommonErrorCode.INVALID_INPUT;
        }
        log.warn("STOMP 프레임 처리 중 알 수 없는 오류: {}", ex.getClass().getName());
        return CommonErrorCode.INTERNAL_ERROR;
    }

    private static StompCommand commandOf(Message<byte[]> clientMessage) {
        if (clientMessage == null) {
            return null;
        }
        StompHeaderAccessor accessor =
                MessageHeaderAccessor.getAccessor(clientMessage, StompHeaderAccessor.class);
        return accessor == null ? null : accessor.getCommand();
    }
}
