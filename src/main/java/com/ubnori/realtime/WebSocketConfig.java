package com.ubnori.realtime;

import com.ubnori.global.config.CorsProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * 실시간 연결 설정. 브라우저는 {@code /ws}로 순정 웹소켓(SockJS 없음)을 열고 STOMP로 대화한다. 연결 인증은 {@link
 * StompAuthInterceptor}가 STOMP CONNECT 프레임에서 한다(브라우저는 웹소켓을 시작할 때 헤더를 보낼 수 없다).
 *
 * <p>중계는 서버 한 대 안의 기본 중계기다(서버가 여러 대일 때의 중계는 #37). 주소 접두사: 서버로 보내는 곳 {@code /app}, 서버가 뿌리는 곳 {@code
 * /topic}(여럿에게)·{@code /queue}(한 사람에게), 한 사람에게 보내는 사용자 주소 {@code /user}.
 */
@Configuration
@EnableWebSocketMessageBroker
@EnableConfigurationProperties({WebSocketProperties.class, GameEmoteProperties.class})
class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    static final String ENDPOINT = "/ws";

    private final WebSocketProperties properties;
    private final CorsProperties cors;
    private final StompAuthInterceptor authInterceptor;
    private final StompErrorHandler errorHandler;
    private final ConnectTimeoutGuard connectTimeoutGuard;

    /**
     * 중계기가 스스로 만드는 {@code TaskScheduler} 빈(하트비트용). 설정 클래스가 중계기 설정에서 다시 쓰이므로 지연해서 받는다(순환 방지). 이 빈
     * 때문에 {@code @Scheduled} 작업이 이쪽으로 옮겨 가지 않게 {@link com.ubnori.global.config.SchedulingConfig}가
     * 따로 둔다.
     */
    private final TaskScheduler brokerScheduler;

    WebSocketConfig(
            WebSocketProperties properties,
            CorsProperties cors,
            StompAuthInterceptor authInterceptor,
            StompErrorHandler errorHandler,
            ConnectTimeoutGuard connectTimeoutGuard,
            @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler brokerScheduler) {
        this.properties = properties;
        this.cors = cors;
        this.authInterceptor = authInterceptor;
        this.errorHandler = errorHandler;
        this.connectTimeoutGuard = connectTimeoutGuard;
        this.brokerScheduler = brokerScheduler;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.setErrorHandler(errorHandler);
        // 한 연결의 프레임을 받은 순서대로 처리한다: "구독 → sync" 순서가 서버에서도 지켜진다.
        registry.setPreserveReceiveOrder(true);
        // 접속을 허용하는 출처는 CORS와 같은 목록이다. 비어 있으면 다른 출처의 브라우저 접속은 모두 거절된다.
        registry.addEndpoint(ENDPOINT)
                .setAllowedOrigins(cors.allowedOrigins().toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
        // 방송을 낸 순서대로 클라이언트에 나가게 한다(기본은 여러 스레드가 보내 순서가 바뀔 수 있다).
        registry.setPreservePublishOrder(true);
        long heartbeat = properties.heartbeat().toMillis();
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[] {heartbeat, heartbeat})
                .setTaskScheduler(brokerScheduler);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authInterceptor);
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registry) {
        registry.setMessageSizeLimit((int) properties.messageSizeLimit().toBytes());
        registry.addDecoratorFactory(connectTimeoutGuard);
    }
}
