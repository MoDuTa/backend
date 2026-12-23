package com.moduta.simulator.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;

/** 답하지 않는 요청의 대기는 서블릿 컨테이너가 하므로 실제 Tomcat에 HTTP로 부른다. */
@IntegrationTest
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "moduta.simulator.pg.no-response-hold=5s",
            "server.tomcat.threads.max=2",
            "server.tomcat.threads.min-spare=2",
            "spring.datasource.hikari.maximum-pool-size=2"
        })
class InternalPgNoResponseTest {

    private static final Duration HOLD = Duration.ofSeconds(5);
    private static final String APPROVALS = "/internal/simulator/pg/approvals";

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("API-SIM-16 답하지 않는 요청은 기록을 커밋한 뒤 기다렸다가 본문 없는 503으로 연결을 닫고, 그동안 요청 스레드와 DB 연결을 쓰지 않는다")
    void holdsWithoutThreadAndConnection() throws Exception {
        long startedAt = System.nanoTime();
        List<CompletableFuture<HttpResponse<String>>> held = IntStream.range(0, 10)
                .mapToObj(i -> client.sendAsync(
                        approval("P" + i, "NO_RESPONSE_APPROVE"), HttpResponse.BodyHandlers.ofString()))
                .toList();

        // 스레드와 연결이 2개뿐이라 잡고 있으면 이 요청들은 기다린다
        HttpResponse<String> normal = client.send(approval("NORMAL", "APPROVE"), HttpResponse.BodyHandlers.ofString());
        await().atMost(HOLD).until(this::countPayments, count -> count == 11);
        HttpResponse<String> found =
                client.send(request(APPROVALS + "/P9").GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(held).noneMatch(CompletableFuture::isDone);
        assertThat(normal.statusCode()).isEqualTo(200);
        assertThat(found.body()).contains("\"APPROVED\"");
        for (CompletableFuture<HttpResponse<String>> request : held) {
            HttpResponse<String> response = request.get();
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.body()).isEmpty();
            assertThat(response.headers().firstValue("Connection")).hasValue("close");
        }
        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isGreaterThanOrEqualTo(HOLD);
    }

    private int countPayments() {
        return jdbc.sql("SELECT count(*) FROM mock_payment")
                .query(Integer.class)
                .single();
    }

    private HttpRequest approval(String paymentId, String mockCard) {
        return request(APPROVALS)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"paymentId":"%s","amount":1000,"mockCard":"%s"}""".formatted(paymentId, mockCard)))
                .build();
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20));
        MockHttpServletRequest trusted =
                TrustedRequests.fromService(ServiceModule.PAYMENT).postProcessRequest(new MockHttpServletRequest());
        trusted.getHeaderNames()
                .asIterator()
                .forEachRemaining(name -> builder.header(name, String.valueOf(trusted.getHeader(name))));
        return builder;
    }
}
