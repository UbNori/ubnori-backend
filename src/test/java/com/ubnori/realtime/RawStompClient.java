package com.ubnori.realtime;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 테스트용 STOMP 클라이언트. 라이브러리 대신 프레임 글자를 직접 보내고 읽는다: 잘못된 프레임(CONNECT 없이 SUBSCRIBE, 두 번째 CONNECT, 이상한
 * 헤더)을 그대로 보낼 수 있어야 보안 규칙을 확인할 수 있기 때문이다.
 */
final class RawStompClient implements AutoCloseable {

    static final Duration WAIT = Duration.ofSeconds(5);

    /** 서버가 보낸 STOMP 프레임 하나. */
    record Frame(String command, Map<String, String> headers, String body) {
        String header(String name) {
            return headers.get(name);
        }
    }

    private final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
    private final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
    private final WebSocketSession session;

    private RawStompClient(int port, String origin) throws Exception {
        var headers = new WebSocketHttpHeaders();
        if (origin != null) {
            headers.setOrigin(origin);
        }
        var handler =
                new TextWebSocketHandler() {
                    @Override
                    protected void handleTextMessage(WebSocketSession s, TextMessage message) {
                        parse(message.getPayload());
                    }

                    @Override
                    public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
                        closed.complete(status);
                    }
                };
        this.session =
                new StandardWebSocketClient()
                        .execute(handler, headers, URI.create("ws://localhost:" + port + "/ws"))
                        .get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    /** 웹소켓을 연다(STOMP는 아직 시작하지 않는다). origin이 null이면 Origin 헤더를 보내지 않는다. */
    static RawStompClient open(int port, String origin) throws Exception {
        return new RawStompClient(port, origin);
    }

    /** CONNECT 프레임 글자. token이 null이면 Authorization 헤더가 없다. */
    static String connect(String token, String... extraHeaders) {
        StringBuilder frame =
                new StringBuilder(
                        "CONNECT\naccept-version:1.2\nhost:localhost\nheart-beat:10000,10000\n");
        if (token != null) {
            frame.append("Authorization:Bearer ").append(token).append('\n');
        }
        for (String header : extraHeaders) {
            frame.append(header).append('\n');
        }
        return frame.append("\n\0").toString();
    }

    static String subscribe(String destination) {
        return "SUBSCRIBE\nid:sub-"
                + Math.abs(destination.hashCode())
                + "\ndestination:"
                + destination
                + "\n\n\0";
    }

    static String send(String destination, String body) {
        return "SEND\ndestination:" + destination + "\ncontent-type:text/plain\n\n" + body + "\0";
    }

    void sendRaw(String frame) throws Exception {
        session.sendMessage(new TextMessage(frame));
    }

    /** 다음 프레임. 시간 안에 오지 않으면 null이다. */
    Frame next() throws InterruptedException {
        return frames.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** 일정 시간 동안 프레임이 하나도 안 오는지 확인할 때 쓴다. */
    Frame nextWithin(Duration timeout) throws InterruptedException {
        return frames.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** 연결이 닫힐 때까지 기다린다. 시간 안에 안 닫히면 null이다. */
    CloseStatus awaitClose(Duration timeout) throws Exception {
        try {
            return closed.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            return null;
        }
    }

    boolean isOpen() {
        return session.isOpen();
    }

    @Override
    public void close() throws Exception {
        if (session.isOpen()) {
            session.close();
        }
    }

    private void parse(String payload) {
        for (String raw : payload.split("\0", -1)) {
            String text = raw.stripLeading();
            if (text.isEmpty()) {
                continue; // 하트비트
            }
            int blank = text.indexOf("\n\n");
            String head = blank < 0 ? text : text.substring(0, blank);
            String body = blank < 0 ? "" : text.substring(blank + 2);
            String[] lines = head.split("\n");
            Map<String, String> headers = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    headers.putIfAbsent(
                            lines[i].substring(0, colon), lines[i].substring(colon + 1));
                }
            }
            frames.add(new Frame(lines[0], headers, body));
        }
    }
}
