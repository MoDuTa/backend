package com.moduta.notification.infra.push;

import static com.moduta.notification.application.port.PushProvider.Outcome.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.port.PushProvider;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-03 알림 저장 및 전송. 단일 기기에 한 번만 POST하고 응답이 없으면 접수 불명으로 둔다. */
@Component
@ConditionalOnProperty(name = "moduta.notification.push.enabled", havingValue = "true")
public class FcmPushProvider implements PushProvider {
    private static final long MAX_ANDROID_TTL_SECONDS = Duration.ofDays(28).toSeconds();
    private final DatabaseTime time;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .version(HttpClient.Version.HTTP_1_1)
            .build();
    private final JsonMapper json;
    private final URI endpoint;
    private final Path tokenFile;
    private final Duration timeout;

    @Autowired
    FcmPushProvider(
            JsonMapper json,
            DatabaseTime time,
            @Value("${moduta.notification.push.project-id}") String project,
            @Value("${moduta.notification.push.access-token-file}") Path tokenFile) {
        this(json, time, endpoint(project), tokenFile, Duration.ofSeconds(10));
    }

    FcmPushProvider(JsonMapper json, DatabaseTime time, URI endpoint, Path tokenFile, Duration timeout) {
        this.json = json;
        this.time = time;
        this.endpoint = endpoint;
        this.tokenFile = tokenFile;
        this.timeout = timeout;
    }

    private static URI endpoint(String project) {
        if (!project.matches("[a-z][a-z0-9-]{4,28}[a-z0-9]")) throw new IllegalArgumentException("Invalid FCM project");
        return URI.create("https://fcm.googleapis.com/v1/projects/" + project + "/messages:send");
    }

    @Override
    public Sender prepare() {
        try {
            String access = Files.readString(tokenFile).strip();
            if (access.matches("[A-Za-z0-9._~+/-]+=*"))
                return (token, id, deadline) -> send(access, token, id, deadline);
        } catch (IOException ignored) {
            // 경로와 파일 내용을 오류에 포함하지 않는다.
        }
        throw new IllegalStateException("FCM credential unavailable");
    }

    private Result send(String access, String token, String id, Instant deadline) {
        var unauthorized = new AtomicBoolean();
        try {
            var now = time.now();
            if (!now.isBefore(deadline)) return new Result(EXPIRED);
            long seconds = Duration.between(now, deadline).toSeconds();
            long ttl = Math.min(seconds, MAX_ANDROID_TTL_SECONDS);
            String expiration = seconds == 0 ? "0" : Long.toString(deadline.getEpochSecond());
            var message = Map.of(
                    "token",
                    token,
                    "android",
                    Map.of("ttl", ttl + "s"),
                    "apns",
                    Map.of("headers", Map.of("apns-expiration", expiration)),
                    "notification",
                    Map.of("title", "모두타", "body", "새 알림이 있습니다."),
                    "data",
                    Map.of("notificationId", id));
            var request = HttpRequest.newBuilder(endpoint)
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + access)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(Map.of("message", message))))
                    .build();
            // 헤더 뒤 본문 수신이 끊겨도 401을 받은 회차는 멈춘다.
            HttpResponse<byte[]> response = client.send(request, info -> {
                unauthorized.set(info.statusCode() == 401);
                return HttpResponse.BodySubscribers.ofByteArray();
            });
            return classify(response.statusCode(), json.readTree(response.body()), response.headers());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException failure) {
            if (!unauthorized.get()) return new Result(transportFailure(failure));
        } catch (RuntimeException ignored) {
            // 응답 원문을 기록하지 않는다.
        }
        return unknown(unauthorized.get());
    }

    // 연결을 수립하지 못한 경우만 미전달이 확실하다. 전송 뒤 응답 지연·단절은 재시도하지 않는다.
    static Outcome transportFailure(IOException failure) {
        return failure instanceof ConnectException || failure instanceof HttpConnectTimeoutException
                ? UNAVAILABLE
                : UNKNOWN;
    }

    private static Result unknown(boolean unauthorized) {
        return new Result(UNKNOWN, Duration.ZERO, unauthorized ? AuthFailure.UNCLASSIFIED : AuthFailure.NONE);
    }

    private static boolean hasFcmError(JsonNode error, String code) {
        for (var detail : error.path("details")) {
            if ("type.googleapis.com/google.firebase.fcm.v1.FcmError"
                            .equals(detail.path("@type").asString(""))
                    && code.equals(detail.path("errorCode").asString(""))) return true;
        }
        return false;
    }

    private Result classify(int status, JsonNode body, HttpHeaders headers) {
        if (status == 200 && body.path("name").asString("").matches("projects/[^/]+/messages/[^/]+"))
            return new Result(ACCEPTED);
        var error = body.path("error");
        if (error.path("code").asInt(-1) != status || body.has("name")) return unknown(status == 401);
        if (status == 401) {
            var failure = hasFcmError(error, "THIRD_PARTY_AUTH_ERROR") ? AuthFailure.THIRD_PARTY : AuthFailure.COMMON;
            return new Result(REJECTED, Duration.ZERO, failure);
        }
        String reason = error.path("status").asString("");
        if (status == 404 && reason.equals("NOT_FOUND") && hasFcmError(error, "UNREGISTERED"))
            return new Result(TOKEN_INVALID);
        if (status == 429 && (reason.equals("RESOURCE_EXHAUSTED") || reason.equals("QUOTA_EXCEEDED")))
            return new Result(QUOTA_EXCEEDED, retryAfter(headers));
        if (status == 503 && reason.equals("UNAVAILABLE")) return new Result(UNAVAILABLE, retryAfter(headers));
        return switch (status) {
            case 400, 403, 404 -> new Result(REJECTED);
            default -> new Result(UNKNOWN);
        };
    }

    private Duration retryAfter(HttpHeaders headers) {
        String value = headers.firstValue("Retry-After").orElse("0");
        if (value.matches("[0-9]+")) return Duration.ofSeconds(Long.parseLong(value));
        var until =
                ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        return Duration.ofSeconds(until.getEpochSecond() - Instant.now().getEpochSecond());
    }
}
