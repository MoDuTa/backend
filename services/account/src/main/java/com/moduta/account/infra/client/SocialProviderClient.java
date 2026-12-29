package com.moduta.account.infra.client;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.SocialProvider;
import com.moduta.account.domain.AccountInputs;
import com.moduta.account.domain.PersonalData;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결. 제공자 회원 고유번호만 읽는다. */
@Component
public class SocialProviderClient implements SocialProvider {
    private final PersonalData data;
    private final Environment env;
    private final JsonMapper json;
    private final HttpClient http;
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final String KAKAO = "https://kauth.kakao.com/oauth";
    private static final String NAVER = "https://nid.naver.com/oauth2";

    @Autowired
    public SocialProviderClient(Environment env, JsonMapper json, PersonalData data) {
        this(
                env,
                json,
                data,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    }

    SocialProviderClient(Environment env, JsonMapper json, PersonalData data, HttpClient http) {
        this.data = data;
        this.env = env;
        this.json = json;
        this.http = http;
    }

    private String setting(String provider, String name) {
        String value = env.getProperty("moduta.account.social." + provider.toLowerCase(Locale.ROOT) + "." + name);
        if (value == null || value.isBlank()) throw ACC_SOCIAL_PROVIDER_UNAVAILABLE.failure();
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    // 두 pod가 요청마다 같은 PKCE 검증값을 복원한다. 인가 번호만으로는 검증값을 만들 수 없다.
    private String verifier(String provider, String state) {
        return data.digest("social", 1, "PKCE", provider, state);
    }

    private String parameters(String provider, String state) {
        return "client_id=" + setting(provider, "client-id") + "&redirect_uri=" + setting(provider, "redirect-uri")
                + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
    }

    @Override
    public String authorizeUrl(String provider, String state) {
        setting(provider, "client-secret");
        return ("KAKAO".equals(provider) ? KAKAO : NAVER) + "/authorize?response_type=code&"
                + parameters(provider, state)
                + ("NAVER".equals(provider) ? "&scope=openid" : "")
                + "&code_challenge_method=S256&code_challenge="
                + Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(HexFormat.of().parseHex(AccountInputs.digest(verifier(provider, state))));
    }

    @Override
    public String subject(String provider, String state, String code) {
        boolean isKakao = "KAKAO".equals(provider);
        var form = "grant_type=authorization_code&" + parameters(provider, state) + "&client_secret="
                + setting(provider, "client-secret") + "&code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
                + "&code_verifier=" + verifier(provider, state);
        var tokenResponse = send(HttpRequest.newBuilder(URI.create((isKakao ? KAKAO : NAVER) + "/token"))
                .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(form)));
        String error = tokenResponse.path("error").asString("");
        if ("invalid_grant".equals(error) || "access_denied".equals(error)) throw ACC_SOCIAL_AUTH_INVALID.failure();
        String token = tokenResponse.path("access_token").asString("");
        if (!error.isEmpty() || !tokenResponse.path("access_token").isString() || !token.matches("[!-~]+"))
            throw ACC_SOCIAL_PROVIDER_UNAVAILABLE.failure();
        var url = isKakao ? "https://kapi.kakao.com/v1/user/access_token_info" : "https://openapi.naver.com/v1/nid/me";
        var info = send(HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .GET());
        var id = isKakao ? info.path("id") : info.path("response").path("id");
        if (isKakao
                ? !id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() <= 0
                : !"00".equals(info.path("resultcode").asString(""))
                        || !id.isString()
                        || id.asString().isBlank()) throw ACC_SOCIAL_PROVIDER_UNAVAILABLE.failure();
        return id.asString();
    }

    private JsonNode send(HttpRequest.Builder request) {
        // JDK 21에서는 헤더 수신 후 본문이 멈출 수도 있어 본문 완료까지 기다리는 시간을 제한한다.
        var pending = http.sendAsync(request.timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofString());
        try {
            var response = pending.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() == 200 || response.statusCode() == 400) {
                var body = json.readTree(response.body());
                if (response.statusCode() == 200 || body.has("error")) return body;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException
                | TimeoutException
                | CancellationException
                | tools.jackson.core.JacksonException ignored) {
            // 제공자 본문이나 토큰이 포함될 수 있어 원본 예외를 전달하지 않는다.
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
        throw ACC_SOCIAL_PROVIDER_UNAVAILABLE.failure();
    }
}
