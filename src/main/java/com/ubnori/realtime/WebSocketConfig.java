package com.ubnori.realtime;

import com.ubnori.global.config.CorsProperties;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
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
@EnableConfigurationProperties(WebSocketProperties.class)
class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    static final String ENDPOINT = "/ws";

    private final WebSocketProperties properties;
    private final CorsProperties cors;
    private final StompAuthInterceptor authInterceptor;
    private final StompErrorHandler errorHandler;
    private final ConnectTimeoutGuard connectTimeoutGuard;

    /**
     * 중계기의 하트비트용 스케줄러. 스프링 빈으로 두지 않는다: {@code TaskScheduler} 빈이 하나라도 있으면 부트가 기본 스케줄러를 만들지 않아
     * {@code @Scheduled} 작업(증명서 파기 등)이 이 스케줄러로 옮겨 가기 때문이다.
     */
    private final ThreadPoolTaskScheduler heartbeatScheduler = new ThreadPoolTaskScheduler();

    WebSocketConfig(
            WebSocketProperties properties,
            CorsProperties cors,
            StompAuthInterceptor authInterceptor,
            StompErrorHandler errorHandler,
            ConnectTimeoutGuard connectTimeoutGuard) {
        this.properties = properties;
        this.cors = cors;
        this.authInterceptor = authInterceptor;
        this.errorHandler = errorHandler;
        this.connectTimeoutGuard = connectTimeoutGuard;
        heartbeatScheduler.setPoolSize(1);
        heartbeatScheduler.setThreadNamePrefix("ws-heartbeat-");
        heartbeatScheduler.setDaemon(true);
        heartbeatScheduler.initialize();
    }

    @PreDestroy
    void shutdown() {
        heartbeatScheduler.shutdown();
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.setErrorHandler(errorHandler);
        // 접속을 허용하는 출처는 CORS와 같은 목록이다. 비어 있으면 다른 출처의 브라우저 접속은 모두 거절된다.
        registry.addEndpoint(ENDPOINT)
                .setAllowedOrigins(cors.allowedOrigins().toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
        long heartbeat = properties.heartbeat().toMillis();
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[] {heartbeat, heartbeat})
                .setTaskScheduler(heartbeatScheduler);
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
