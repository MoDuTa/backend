package com.moduta.notification;

import static com.moduta.common.core.http.ModutaHeaders.SESSION_ID;
import static com.moduta.common.core.user.UserRole.TENANT_MASTER;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.notification.infra.event.consume.intake.AlertHandler;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-03 알림 저장 및 전송, F-NTF-02 내 알림 확인. 통신 장애 수신과 탭 복귀를 함께 확인한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class PopupReconnectIntegrationTest {
    private static final String CONNECTIONS = "/me/notification/web-connections";
    private static final String POPUPS = CONNECTIONS + "/{id}/popups";
    private static final String INBOX = "/me/notification/notifications";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    AlertHandler alerts;

    @MockitoBean
    DatabaseTime time;

    private void tab(String id, OffsetDateTime lastSeen) {
        jdbc.sql("""
                INSERT INTO web_connection(connection_id,account_id,role_code,tenant_id,session_id,last_seen_at,expires_at,created_at)
                VALUES (?,'admin','TENANT_MASTER','001','s1',?,?,?)
                """).params(id, lastSeen, lastSeen.plusSeconds(30), lastSeen).update();
    }

    private EventEnvelope outage(OffsetDateTime at) {
        var payload = json.createObjectNode()
                .put("alertType", "COMM_OUTAGE")
                .put("targetTenantId", "001")
                .put("occurredAt", at.toString())
                .put("validUntil", at.plusHours(24).toString())
                .put("priority", "NORMAL")
                .put("causeId", "001:" + at)
                .put("businessId", "42");
        payload.putArray("targetRoles").add("TENANT_MASTER").add("TENANT_GENERAL");
        payload.putObject("params").put("startedAt", at.toString()).put("lostBikeCount", 3);
        return new EventEnvelope(UUID.randomUUID(), "EV-RNT-07", 1, at, "001", payload);
    }

    @Test
    @DisplayName("API-NTF-06~10 EV-RNT-07 통신 장애는 유효한 탭에만 팝업을 보내고 5분 뒤 복귀한 탭에서는 알림함으로 확인한다")
    void missedOutage() throws Exception {
        var user = fromGateway()
                .user(TENANT_MASTER, "admin")
                .userTenant(new TenantId("001"))
                .header(SESSION_ID, "s1");
        // 접속 갱신과 트리거는 PostgreSQL 시각을 쓰므로 복귀를 현재로 놓고 수신 시각만 고정한다.
        var back = jdbc.sql("SELECT clock_timestamp()")
                .query(OffsetDateTime.class)
                .single()
                .withOffsetSameInstant(ZoneOffset.ofHours(9));
        var received = back.minusSeconds(5);
        tab("hidden", back.minusMinutes(5));
        tab("boundary", received.minusSeconds(30));
        tab("active", received.minusSeconds(1));
        when(time.now()).thenReturn(received.toInstant());
        var event = outage(received);
        alerts.handle(event, "001.rental.notification-requested");
        assertThat(jdbc.sql("SELECT connection_id FROM delivery WHERE channel='POPUP'")
                        .query(String.class)
                        .list())
                .containsExactly("active");

        when(time.now()).thenReturn(back.toInstant());
        mvc.perform(get(POPUPS, "hidden").with(user))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NTF_CONNECTION_NOT_FOUND"));
        var registration = mvc.perform(post(CONNECTIONS).with(user))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        var fresh = json.readTree(registration).at("/data/connectionId").asString();
        assertThat(fresh).isNotIn("hidden", "boundary", "active");
        alerts.handle(event, "001.rental.notification-requested");
        mvc.perform(get(POPUPS, fresh).with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.popups").isEmpty());
        var list = mvc.perform(get(INBOX).with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].kind").value("COMM_OUTAGE"))
                .andExpect(jsonPath("$.data[0].isRead").value(false))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        var id = json.readTree(list).at("/data/0/notificationId").asString();
        mvc.perform(get(POPUPS, "active").with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.popups.length()").value(1))
                .andExpect(jsonPath("$.data.popups[0].notificationId").value(id));
        mvc.perform(get(INBOX + "/unread-count").with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(1));
        mvc.perform(post(INBOX + "/{id}/reads", id).with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isFirstRead").value(true))
                .andExpect(jsonPath("$.data.params.lostBikeCount").value(3))
                .andExpect(jsonPath("$.data.unreadCount").value(0));
    }
}
