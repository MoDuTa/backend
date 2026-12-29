package com.moduta.account.infra.client;

import static com.moduta.account.domain.AccountError.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.error.BusinessException;
import java.net.http.*;
import java.net.http.HttpResponse.BodyHandler;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결 */
class SocialProviderClientTest {
    private final HttpClient http = mock(HttpClient.class);
    private final MockEnvironment env = new MockEnvironment();
    private final SocialProviderClient client =
            new SocialProviderClient(env, JsonMapper.builder().build(), new PersonalData(env), http);

    private void configure(String provider) {
        String prefix = "moduta.account.social." + provider.toLowerCase(Locale.ROOT) + ".";
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        env.setProperty(
                "moduta.account.protection.social.keys.1", Base64.getEncoder().encodeToString(key));
        env.setProperty(prefix + "client-id", "public");
        env.setProperty(prefix + "client-secret", "private");
        env.setProperty(prefix + "redirect-uri", "https://example.invalid/login");
    }

    private String form(HttpRequest request) {
        var body = HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override
            public void onSubscribe(Flow.Subscription s) {
                body.onSubscribe(s);
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                body.onNext(java.util.List.of(buffer));
            }

            @Override
            public void onError(Throwable error) {
                body.onError(error);
            }

            @Override
            public void onComplete() {
                body.onComplete();
            }
        });
        return body.getBody().toCompletableFuture().join();
    }

    @SuppressWarnings("unchecked")
    private CompletableFuture<HttpResponse<String>> reply(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        return CompletableFuture.completedFuture(response);
    }

    @ParameterizedTest
    @ValueSource(strings = {"KAKAO", "NAVER"})
    @DisplayName("F-ACC-02·27 기본 · 공식 인가 경로와 코드 교환 후 제공자별 회원 고유번호만 읽는다")
    void exchange(String provider) throws Exception {
        configure(provider);
        boolean kakao = provider.equals("KAKAO");
        String base = kakao ? "https://kauth.kakao.com/oauth" : "https://nid.naver.com/oauth2";
        String url = client.authorizeUrl(provider, "request");
        assertThat(url)
                .startsWith(base + "/authorize?")
                .contains("state=request", "response_type=code", "client_id=public")
                .doesNotContain("private", "email", "phone", "name");
        if (!kakao) assertThat(url).contains("&scope=openid&");
        var token = reply(200, "{\"access_token\":\"fixture\"}");
        var info = reply(200, kakao ? "{\"id\":1234}" : "{\"resultcode\":\"00\",\"response\":{\"id\":\"user_id\"}}");
        when(http.sendAsync(any(), org.mockito.ArgumentMatchers.<BodyHandler<String>>any()))
                .thenReturn(token)
                .thenReturn(info);
        assertThat(client.subject(provider, "request", "auth")).isEqualTo(kakao ? "1234" : "user_id");
        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(2)).sendAsync(requests.capture(), any());
        var first = requests.getAllValues().getFirst();
        assertThat(first.uri().toString()).isEqualTo(base + "/token");
        assertThat(first.method()).isEqualTo("POST");
        String verifier = form(first).split("code_verifier=")[1].split("&")[0];
        String challenge = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        assertThat(url)
                .contains("code_challenge_method=S256", "code_challenge=" + challenge)
                .doesNotContain(verifier);
        assertThat(client.authorizeUrl(provider, "another")).doesNotContain(challenge);
        var second = requests.getValue();
        assertThat(second.uri().toString())
                .isEqualTo(
                        kakao
                                ? "https://kapi.kakao.com/v1/user/access_token_info"
                                : "https://openapi.naver.com/v1/nid/me");
        assertThat(second.headers().firstValue("Authorization")).contains("Bearer fixture");
    }

    @ParameterizedTest
    @ValueSource(strings = {"9223372036854775808", "-9223372036854775809"})
    @DisplayName("F-ACC-02·27 E1 · long 범위를 벗어난 카카오 회원 번호는 제공자 오류로 처리한다")
    void outOfRange(String id) throws Exception {
        configure("KAKAO");
        var token = reply(200, "{\"access_token\":\"fixture\"}");
        var info = reply(200, "{\"id\":" + id + "}");
        when(http.sendAsync(any(), org.mockito.ArgumentMatchers.<BodyHandler<String>>any()))
                .thenReturn(token)
                .thenReturn(info);
        assertThatThrownBy(() -> client.subject("KAKAO", "state", "code"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_SOCIAL_PROVIDER_UNAVAILABLE));
    }

    @Test
    @DisplayName("F-ACC-02·27 E1 · 본문이 끝나지 않으면 요청을 취소하고 제공자 오류로 처리한다")
    void stalledBody() {
        configure("NAVER");
        var pending = new CompletableFuture<HttpResponse<String>>();
        when(http.sendAsync(any(), org.mockito.ArgumentMatchers.<BodyHandler<String>>any()))
                .thenReturn(pending);
        assertThatThrownBy(() -> client.subject("NAVER", "state", "code"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_SOCIAL_PROVIDER_UNAVAILABLE));
        assertThat(pending).isCancelled();
    }

    @Test
    @DisplayName("F-ACC-02·27 E1 · 설정 누락·코드 거부·응답 지연·잘못된 본문은 인증 결과로 쓰지 않는다")
    void failure() throws Exception {
        assertThatThrownBy(() -> client.authorizeUrl("NAVER", "state"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ACC_SOCIAL_PROVIDER_UNAVAILABLE));
        configure("NAVER");
        var rejected = reply(400, "{\"error\":\"invalid_grant\"}");
        var broken = reply(200, "{}");
        when(http.sendAsync(any(), org.mockito.ArgumentMatchers.<BodyHandler<String>>any()))
                .thenReturn(rejected)
                .thenReturn(CompletableFuture.failedFuture(new HttpTimeoutException("timeout")))
                .thenReturn(broken);
        for (var error : new com.moduta.account.domain.AccountError[] {
            ACC_SOCIAL_AUTH_INVALID, ACC_SOCIAL_PROVIDER_UNAVAILABLE, ACC_SOCIAL_PROVIDER_UNAVAILABLE
        }) {
            assertThatThrownBy(() -> client.subject("NAVER", "state", "code"))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(error));
        }
    }
}
