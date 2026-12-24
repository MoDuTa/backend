package com.moduta.account.infra.client;

import static com.moduta.account.domain.AccountError.*;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-01 시민 전화번호 회원가입. 외부 조회에는 내부 서비스 토큰을 전송하지 않는다. */
@Slf4j
@Component
public class OctomoClient {
    private final JsonMapper json;
    private final URI endpoint;
    private final String key;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public OctomoClient(
            JsonMapper json,
            @Value("${moduta.account.octomo.api-key:}") String key,
            @Value("${moduta.account.octomo.base-url:https://api.octoverse.kr/octomo/v1}") String base) {
        this.json = json;
        this.key = key;
        this.endpoint = URI.create(base + "/public/message/exists");
    }

    public boolean arrived(String phone, String message) {
        if (key.isBlank()) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        var payload = json.writeValueAsBytes(Map.of("mobileNum", phone, "text", message, "withinMinutes", 5));
        var request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json")
                .header("Authorization", "Octomo " + key)
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            // Octomo의 POST 조회는 정상 응답으로 201 Created를 반환한다.
            int status = response.statusCode();
            if (status != 201 && status != 200) {
                log.warn("Octomo lookup HTTP {}", status);
                return false;
            }
            var body = json.readTree(response.body());
            if (body == null || !body.path("exists").isBoolean()) {
                log.warn("Octomo lookup invalid response");
                return false;
            }
            return body.path("exists").asBoolean();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (tools.jackson.core.JacksonException e) {
            log.warn("Octomo lookup invalid response");
            return false;
        } catch (java.io.IOException e) {
            log.warn("Octomo lookup connection failure");
            return false;
        }
    }
}
