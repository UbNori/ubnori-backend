package com.ubnori.realtime;

import com.ubnori.game.state.GameSessionService;
import com.ubnori.global.exception.CommonErrorCode;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 구독·전송 주소 허용 목록. **목록에 없는 것은 모두 거절**이고, 이후 이슈(#26 이벤트, #28 매칭)는 규칙을 더하기만 한다.
 *
 * <table>
 *   <tr><th>동작</th><th>주소</th><th>허용</th></tr>
 *   <tr><td>SUBSCRIBE</td><td>{@code /user/queue/<이름>}</td><td>인증된 연결(자기 연결로만 온다)</td></tr>
 *   <tr><td>SUBSCRIBE</td><td>{@code /topic/games/<게임 번호>}</td><td>그 판의 참가자만</td></tr>
 *   <tr><td>SEND</td><td>{@code /app/games/<게임 번호>/throw|move|emote|sync}</td><td>인증된 연결(참가자 확인은 처리기가 한다)</td></tr>
 * </table>
 *
 * 주소는 정확히 해석한다: 허용 글자(영문 소문자·대문자·숫자·{@code /}·{@code _}·{@code -})만 인정하고, 대소문자를 구분하며, 빈 구간({@code
 * //})·끝 슬래시·{@code ..}·와일드카드는 모두 거절한다. 클라이언트가 {@code /topic}·{@code /queue}·{@code /user/<다른
 * 회원>/...}로 직접 보내는 것도 거절한다(기본 중계기는 받은 대로 구독자에게 뿌리기 때문이다).
 */
@Component
class StompDestinationRules {

    private static final String GAME_TOPIC = "/topic/games/";
    private static final String USER_QUEUE = "/user/queue/";

    /** 허용 글자만으로 이뤄진 주소. 점·공백·와일드카드·물음표 같은 것은 처음부터 거른다. */
    private static final Pattern SAFE = Pattern.compile("^[A-Za-z0-9/_-]{1,200}$");

    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_-]+$");

    /**
     * 대전 요청: {@code /app/games/<게임 번호>/(throw|move|emote|sync)}. 처리기는 {@link GameEventController}.
     */
    private static final Pattern GAME_ACTION =
            Pattern.compile(
                    "^/app/games/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/(throw|move|emote|sync)$");

    /** 게임 번호는 서버가 만든 UUID(소문자 36자)다. */
    private static final Pattern GAME_ID =
            Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    private final GameSessionService games;

    StompDestinationRules(GameSessionService games) {
        this.games = games;
    }

    /** 이 회원이 이 주소를 구독해도 되는지 확인한다. 안 되면 {@link StompRejectedException}(또는 판 오류)을 던진다. */
    void checkSubscribe(String destination, long userId) {
        if (!isSafe(destination)) {
            throw forbidden();
        }
        if (destination.startsWith(USER_QUEUE)) {
            String name = destination.substring(USER_QUEUE.length());
            if (NAME.matcher(name).matches()) {
                return;
            }
            throw forbidden();
        }
        if (destination.startsWith(GAME_TOPIC)) {
            String gameId = destination.substring(GAME_TOPIC.length());
            if (GAME_ID.matcher(gameId).matches()) {
                // 없는 판은 GAME_NOT_FOUND, 참가자가 아니면 NOT_GAME_PLAYER가 던져진다.
                games.get(gameId, userId);
                return;
            }
        }
        throw forbidden();
    }

    /**
     * 이 주소로 클라이언트가 보내도 되는지 확인한다. 대전 요청 네 가지({@code /app/games/<번호>/throw|move|emote|sync})만 열려 있다.
     */
    void checkSend(String destination) {
        if (isSafe(destination) && GAME_ACTION.matcher(destination).matches()) {
            return;
        }
        throw forbidden();
    }

    private static boolean isSafe(String destination) {
        return destination != null
                && SAFE.matcher(destination).matches()
                && !destination.contains("//");
    }

    private static StompRejectedException forbidden() {
        return new StompRejectedException(CommonErrorCode.FORBIDDEN);
    }
}
