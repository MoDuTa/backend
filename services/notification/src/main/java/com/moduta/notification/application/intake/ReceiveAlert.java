package com.moduta.notification.application.intake;

import static com.moduta.notification.application.intake.Fields.require;

import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-NTF-03 알림 저장 및 전송. 처리 기록, 배정, 알림함과 최초 전달 대상은 모두 한 거래에서 처리한다. */
@Service
@RequiredArgsConstructor
public class ReceiveAlert {
    private final AssignmentStore assignments;
    private final IntakeStore store;

    @Value("${moduta.notification.intake.enable-proposed-delivery:false}")
    private boolean proposed;

    record Request(
            String source,
            String kind,
            @Nullable String tenant,
            String cause,
            String business,
            OffsetDateTime occurred,
            OffsetDateTime requested,
            OffsetDateTime until,
            String priority,
            JsonNode content) {}

    record Target(String type, String id, @Nullable Long sequence, boolean additional, boolean versionMatches) {}

    @Transactional
    public void execute(
            String source, String code, @Nullable String tenant, OffsetDateTime requested, JsonNode payload) {
        Fields p = new Fields(payload);
        if (code.equals("EV-ACC-08")) {
            require(tenant == null, "tenantId");
            assignments.status(p);
            return;
        }
        String kind = p.text("alertType");
        String business = p.text("businessId");
        OffsetDateTime occurred = p.time("occurredAt");
        if (code.equals("EV-BIL-03")
                && kind.equals("BIL_MANUAL_CHECK")
                && "RELEASED".equals(payload.path("assignAction").asString(""))) {
            p.one("target", "BILLING_OPERATOR");
            p.absent("targetUserId");
            if (p.has("targetRoles")) require(p.roles().equals(Set.of("BILLING_OPERATOR")), "targetRoles");
            if (p.has("targetTenantId")) require(p.text("targetTenantId").equals(tenant), "targetTenantId");
            assignments.change(tenant, p, occurred);
            return;
        }
        String cause = p.text("causeId");
        require(cause.length() <= 200, "causeId");
        var until = p.time("validUntil");
        String priority = p.text("priority");
        Fields m = new Fields(payload.path("params"));
        require(m.json().isObject(), "params");
        if (code.equals("EV-COM-01")) {
            var safe = OpsAlert.content(source, kind, tenant, p, m);
            var start = source.equals("BIKE") ? until.minusHours(24) : requested;
            store.ops(new Request(source, kind, tenant, cause, business, occurred, start, until, priority, safe));
            return;
        }
        PersonalAlert alert = PersonalAlert.resolve(code, kind);
        require(priority.equals(alert.priority()), "priority");
        var roles = alert.recipients(p, m, tenant);
        var content = alert.content(p, m, tenant, requested, until);
        var request = new Request(source, kind, tenant, cause, business, occurred, requested, until, priority, content);
        if (alert.operator()) {
            long seq = p.number("assignSeq");
            boolean refund = alert == PersonalAlert.BIL_DIFF_REFUND_UNCONFIRMED;
            if (!refund && !assignments.change(tenant, p, occurred)) return;
            if (!store.now().isBefore(until)) return;
            var eligibility = assignments.check(tenant, p, refund);
            if (eligibility == AssignmentStore.Eligibility.WAIT)
                throw new IllegalStateException("청구 배정 또는 활성 상태 도착 대기");
            if (eligibility.inbox())
                store.personal(
                        request, alert, new Target("WEB_OPERATOR", p.id("assigneeId"), seq, true, eligibility.popup()));
        } else if (roles.isEmpty()) {
            String account = p.id("targetUserId");
            if (alert.fieldChange() && !assignments.field(tenant, p, m, occurred)) return;
            if (!store.withdrawn(account))
                store.personal(
                        request, alert, new Target("APP", account, null, alert.additional(m, account, proposed), true));
        } else {
            for (String role : roles) {
                store.personal(
                        request, alert, new Target("WEB_ROLE", role, null, alert.additional(m, role, proposed), true));
            }
        }
    }
}
