package com.moduta.notification.infra.push;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.port.PushProvider;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-03 알림 저장 및 전송. 단기 인증 파일 교체 전후를 로컬 HTTP로 재현한다. */
public final class MockFcm implements AutoCloseable {
    private final HttpServer server;
    private final Path file;
    private final AtomicInteger calls = new AtomicInteger();

    public MockFcm(Path directory, String error) throws IOException {
        this(directory, error, error.getBytes(UTF_8).length);
    }

    public MockFcm(Path directory, String error, int declaredLength) throws IOException {
        file = Files.writeString(directory.resolve("credential"), "mock-old");
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
        server.createContext("/messages:send", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                boolean accepted =
                        "Bearer mock-new".equals(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] response = (accepted ? "{\"name\":\"projects/test/messages/1\"}" : error).getBytes(UTF_8);
                calls.incrementAndGet();
                exchange.sendResponseHeaders(accepted ? 200 : 401, accepted ? response.length : declaredLength);
                exchange.getResponseBody().write(response);
                exchange.getResponseBody().flush();
            }
        });
        server.start();
    }

    public PushProvider provider(DatabaseTime time) {
        var uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/messages:send");
        return new FcmPushProvider(JsonMapper.builder().build(), time, uri, file, Duration.ofSeconds(10));
    }

    public void removeCredential() throws IOException {
        Files.delete(file);
    }

    public void rotate() throws IOException {
        Files.writeString(file, "mock-new");
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
