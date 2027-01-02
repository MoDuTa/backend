package com.moduta.notification.api.me;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.mapper.MeWebConnectionApiMapperImpl;
import com.moduta.notification.application.popup.*;
import com.moduta.notification.application.popup.dto.WebConnectionResult;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-03 알림 저장 및 전송. 실제 HTTP 응답이 끝나는 시점은 MockMvc로 확인할 수 없다. */
class PopupHttpResponseTest {
    @Test
    @DisplayName("API-NTF-10 접수 기록이 끝나기 전에 HTTP/1.1 클라이언트가 한글 팝업 전체와 다음 빈 응답을 받는다")
    void completeBeforeConfirmation(@TempDir Path base) throws Exception {
        var connections = mock(ManageWebConnection.class);
        var confirm = mock(ConfirmPopupDelivery.class);
        var json = JsonMapper.builder().build();
        var controller = new MeWebConnectionController(connections, confirm, new MeWebConnectionApiMapperImpl(), json);
        String title = "지자체 통신 장애";
        var popup =
                WebConnectionResult.Popup.builder().title(title).body("자전거 3대").build();
        var result = WebConnectionResult.builder()
                .popupEnabled(true)
                .popups(List.of(popup))
                .build();
        var empty = WebConnectionResult.builder()
                .popupEnabled(true)
                .popups(List.of())
                .build();
        when(connections.execute(any())).thenReturn(empty, result, empty);
        var ports = new ConcurrentLinkedQueue<Integer>();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
                    started.countDown();
                    if (!release.await(20, TimeUnit.SECONDS)) throw new AssertionError("접수 대기 시간 초과");
                    return null;
                })
                .when(confirm)
                .execute(result);

        var tomcat = new Tomcat();
        tomcat.setBaseDir(base.toString());
        tomcat.setPort(0);
        tomcat.getConnector().setProperty("address", "127.0.0.1");
        var context = tomcat.addContext("", base.toString());
        Tomcat.addServlet(context, "popup", new HttpServlet() {
            @Override
            protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
                var user = new CurrentUser("admin", UserRole.CENTRAL_MASTER, null, "s1", null, null, null, null);
                ports.add(request.getRemotePort());
                controller.poll(user, "c", request, response);
            }
        });
        context.addServletMapping("/popups", "popup", false);
        try (var client =
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            tomcat.start();
            var uri = URI.create("http://127.0.0.1:" + tomcat.getConnector().getLocalPort() + "/popups");
            var request = HttpRequest.newBuilder(uri).build();
            var warmup = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray())
                    .get(5, TimeUnit.SECONDS);
            assertThat(warmup.headers().firstValue("Connection")).isEmpty();
            var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                var response = pending.get(5, TimeUnit.SECONDS);
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(response.headers().firstValue("Connection")).contains("close");
                assertThat(response.headers().firstValueAsLong("Content-Length"))
                        .hasValue(response.body().length);
                var received = json.readTree(response.body()).at("/data/popups/0");
                assertThat(received.get("title").asString()).isEqualTo(title);
                assertThat(received.get("body").asString()).isEqualTo("자전거 3대");

                var next = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray())
                        .get(5, TimeUnit.SECONDS);
                assertThat(next.statusCode()).isEqualTo(200);
                assertThat(json.readTree(next.body()).at("/data/popups").toString())
                        .isEqualTo("[]");
                assertThat(next.headers().firstValue("Connection")).isEmpty();
                // 첫 빈 조회의 연결은 그대로 쓰고, 접수 중인 연결만 피한다.
                assertThat(ports).hasSize(3);
                var firstPort = ports.remove();
                assertThat(ports.remove()).isEqualTo(firstPort);
                assertThat(ports.remove()).isNotEqualTo(firstPort);
                verify(confirm, only()).execute(result);
            } finally {
                release.countDown();
            }
        } finally {
            tomcat.stop();
            tomcat.destroy();
        }
    }
}
