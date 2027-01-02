package com.moduta.notification.application.intake;

import static com.moduta.notification.application.intake.Fields.require;

import com.moduta.common.event.EventEnvelope;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-04 계정 이벤트에 따른 푸시 등록 정리. 등록 변경과 같은 계정·세션 잠금으로 재등록을 막는다. */
@Component
@RequiredArgsConstructor
public class BlockRegistration {
    private final JdbcClient jdbc;

    public record Target(String account, @Nullable String session, OffsetDateTime at) {
        public static Target from(EventEnvelope event) {
            var p = new Fields(event.payload());
            if (event.eventType().equals("EV-ACC-02")) {
                String role = p.one("roleCode", "CITIZEN", "DRIVER");
                require(role.equals("DRIVER") || event.tenantId() == null, "tenantId");
                p.text("reason");
                return new Target(p.id("accountId"), p.id("sessionId"), p.time("endedAt"));
            }
            require(event.eventType().equals("EV-ACC-04") && event.tenantId() == null, "withdrawal");
            p.id("withdrawalRequestId");
            return new Target(p.id("userId"), null, p.time("confirmedAt"));
        }
    }

    @Transactional
    public void execute(Target target, UUID eventId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4001))")
                .param(target.account())
                .query()
                .singleRow();
        if (jdbc.sql("SELECT EXISTS(SELECT FROM processed_event WHERE event_id=?)")
                .param(eventId)
                .query(Boolean.class)
                .single()) return;
        if (target.session() == null) {
            jdbc.sql("INSERT INTO account_block(account_id,withdrawn_at) VALUES (?,?) ON CONFLICT DO NOTHING")
                    .params(target.account(), target.at())
                    .update();
        } else {
            jdbc.sql("INSERT INTO session_block(account_id,session_id,ended_at) VALUES (?,?,?) ON CONFLICT DO NOTHING")
                    .params(target.account(), target.session(), target.at())
                    .update();
        }
    }
}
