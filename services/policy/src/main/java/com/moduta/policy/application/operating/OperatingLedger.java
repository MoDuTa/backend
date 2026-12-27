package com.moduta.policy.application.operating;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.domain.PolicyError;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-07·08·11 운영 정책 버전과 변경 원장. 관할 잠금을 잡은 호출자의 트랜잭션에서 발행 대기까지 저장한다. */
@Component
@RequiredArgsConstructor
public class OperatingLedger {
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final OperatingEvents events;

    public void initial(String tenantId, LocalVersion version, OffsetDateTime now) {
        saveVersion(null, new Change("", tenantId, version, "REGISTER", 1, numbers.next(), now), null);
    }

    public void save(
            CurrentUser actor,
            String apiId,
            String tenantId,
            LocalVersion version,
            @Nullable LocalVersion previous,
            String outcome,
            long changeNo,
            OffsetDateTime now) {
        if ("CANCELLED".equals(outcome)) {
            cancel(actor, new Change(apiId, tenantId, version, "CANCEL", changeNo, numbers.next(), now), null);
            return;
        }
        String action = switch (outcome) {
            case "REGISTERED" -> "REGISTER";
            case "RECALCULATED" -> "RECALCULATE";
            case "REPLACED" -> {
                // D-POL-11. 같은 예약을 취소한 바로 다음 순서에 새 버전을 넣고 공지는 교체 한 번만 요청한다.
                Change old = new Change(
                        apiId, tenantId, Objects.requireNonNull(previous), "CANCEL", changeNo - 1, numbers.next(), now);
                cancel(actor, old, version.versionId());
                yield "REPLACE";
            }
            default -> throw new IllegalArgumentException("저장할 수 없는 검토 결과입니다: " + outcome);
        };
        saveVersion(actor, new Change(apiId, tenantId, version, action, changeNo, numbers.next(), now), previous);
    }

    private void saveVersion(@Nullable CurrentUser actor, Change change, @Nullable LocalVersion previous) {
        boolean recalculated = "RECALCULATE".equals(change.action());
        LocalVersion version = change.version();
        String previousId = previous == null ? null : previous.versionId();
        if (!recalculated) {
            insertDocument(actor, change, previousId);
        }
        saveRule(change);
        if (!recalculated
                || !version.products().equals(Objects.requireNonNull(previous).products())) {
            saveProducts(change, recalculated);
        }
        append(actor, change);
        events.changed(change, previousId);
        if (version.reservationId() != null && !recalculated) {
            notice(change, "REPLACE".equals(change.action()) ? "REPLACE" : "PUBLISH", previousId);
        }
    }

    private void insertDocument(@Nullable CurrentUser actor, Change change, @Nullable String previousId) {
        LocalVersion v = change.version();
        if (v.reservationId() == null) {
            jdbc.sql("""
                    UPDATE document_version SET recorded_status = 'PAST'
                    WHERE tenant_id = :tenant AND recorded_status IN ('ACTIVE', 'PLANNED')
                      AND effective_at <= :now AND cancelled_at IS NULL
                    """)
                    .param("tenant", change.tenantId())
                    .param("now", change.at())
                    .update();
        } else if ("REGISTER".equals(change.action())) {
            jdbc.sql("INSERT INTO reservation_scope (reservation_id, tenant_id) VALUES (:id, :tenant)")
                    .param("id", v.reservationId())
                    .param("tenant", change.tenantId())
                    .update();
        }
        String direct = json.writeValueAsString(Map.of(
                "directChangeItems",
                v.directChangeItems(),
                "directChangeMonths",
                v.directChangeMonths(),
                "directChangeFields",
                v.directChangeFields(),
                "directProductFields",
                v.productFields()));
        jdbc.sql("""
                INSERT INTO document_version
                    (version_id, tenant_id, document_type, change_kind, body, summary, registered_by,
                     reservation_id, direct_changes, previous_version_id, effective_at, recorded_status, change_no)
                VALUES (:id, :tenant, 'LOCAL', :kind, :body, :summary, :actor, :reservation,
                        CAST(:direct AS jsonb), :previous, :effective, :status, :number)
                """)
                .param("id", v.versionId())
                .param("tenant", change.tenantId())
                .param("kind", v.changeKind())
                .param("body", v.body())
                .param("summary", v.summary())
                .param("actor", actor == null ? null : actor.userId())
                .param("reservation", v.reservationId())
                .param("direct", direct)
                .param("previous", previousId)
                .param("effective", v.effectiveAt())
                .param("status", v.reservationId() == null ? "ACTIVE" : "PLANNED")
                .param("number", change.number())
                .update();
    }

    private void saveRule(Change change) {
        // 재계산은 아직 시행되지 않은 버전의 조건만 바꾼다. 원문과 최초 등록 순서는 유지한다.
        int rows = jdbc.sql("""
                INSERT INTO operating_rule AS target
                    (version_id, tenant_id, charge_unit_minutes, unit_fee, grace_minutes, fee_cap,
                     theft_hours, loss_hours, refund_days, refund_type, monthly_operating_hours)
                SELECT d.version_id, d.tenant_id, r."chargeUnitMinutes", r."unitFee", r."graceMinutes",
                       r."feeCap", r."theftHours", r."lossHours", r."refundDays", r."refundType", r."monthlyOperatingHours"
                FROM document_version d
                CROSS JOIN jsonb_to_record(CAST(:rule AS jsonb)) AS r(
                    "chargeUnitMinutes" int, "unitFee" int, "graceMinutes" int, "feeCap" int,
                    "theftHours" int, "lossHours" int, "refundDays" int, "refundType" text, "monthlyOperatingHours" jsonb)
                WHERE d.tenant_id = :tenant AND d.version_id = :id AND d.cancelled_at IS NULL
                  AND (d.change_no = :number OR d.effective_at > :now)
                ON CONFLICT (version_id) DO UPDATE SET
                    charge_unit_minutes = excluded.charge_unit_minutes, unit_fee = excluded.unit_fee,
                    grace_minutes = excluded.grace_minutes, fee_cap = excluded.fee_cap,
                    theft_hours = excluded.theft_hours, loss_hours = excluded.loss_hours,
                    refund_days = excluded.refund_days, refund_type = excluded.refund_type,
                    monthly_operating_hours = excluded.monthly_operating_hours
                WHERE target.tenant_id = :tenant
                """)
                .param("rule", json.writeValueAsString(change.version().rule()))
                .param("tenant", change.tenantId())
                .param("id", change.version().versionId())
                .param("number", change.number())
                .param("now", change.at())
                .update();
        if (rows != 1) {
            throw PolicyError.POL_BASE_CHANGED.failure();
        }
    }

    private void saveProducts(Change change, boolean recalculated) {
        LocalVersion v = change.version();
        if (recalculated) {
            jdbc.sql("DELETE FROM pass_product WHERE tenant_id = :tenant AND version_id = :id")
                    .param("tenant", change.tenantId())
                    .param("id", v.versionId())
                    .update();
        }
        if (!v.products().isEmpty()) {
            jdbc.sql("""
                    INSERT INTO pass_product
                        (version_id, tenant_id, product_code, product_name, product_type, price, ride_minutes, validity_days, sale_status)
                    SELECT :id, :tenant, "productCode", "productName", "productType", price, "rideMinutes", "validityDays", "saleStatus"
                    FROM jsonb_to_recordset(CAST(:products AS jsonb)) AS p(
                        "productCode" text, "productName" text, "productType" text, price int,
                        "rideMinutes" int, "validityDays" int, "saleStatus" text)
                    """)
                    .param("id", v.versionId())
                    .param("tenant", change.tenantId())
                    .param("products", json.writeValueAsString(v.products()))
                    .update();
        }
    }

    void releaseSlot(String tenantId, OperatingSchedule.Step step, OffsetDateTime now) {
        boolean replacing = step.outcome().equals("REPLACED");
        if (!replacing && !step.outcome().equals("CANCELLED")) return;
        var old = Objects.requireNonNull(step.original());
        int rows = jdbc.sql("""
                UPDATE document_version
                SET recorded_status = 'CANCELLED', cancelled_at = :now, cancel_reason = :reason
                WHERE tenant_id = :tenant AND version_id = :id AND reservation_id = :reservation
                  AND cancelled_at IS NULL AND effective_at > :now
                """)
                .param("now", now)
                .param("reason", replacing ? "REPLACE" : "CANCEL")
                .param("tenant", tenantId)
                .param("id", old.versionId())
                .param("reservation", old.reservationId())
                .update();
        if (rows != 1) {
            throw PolicyError.POL_RESERVATION_INVALID.failure();
        }
    }

    private void cancel(CurrentUser actor, Change change, @Nullable String replacement) {
        append(actor, change);
        events.cancelled(change, replacement);
        if (replacement == null) {
            notice(change, "REMOVE", null);
        }
    }

    private void append(@Nullable CurrentUser actor, Change change) {
        jdbc.sql("""
                INSERT INTO policy_change (change_id, tenant_id, version_id, change_no, action, actor_id)
                VALUES (:id, :tenant, :version, :number, :action, :actor)
                """)
                .param("id", change.id())
                .param("tenant", change.tenantId())
                .param("version", change.version().versionId())
                .param("number", change.number())
                .param("action", change.action())
                .param("actor", actor == null ? null : actor.userId())
                .update();
        if (actor == null) return;
        UUID eventId = events.audit(actor, change);
        jdbc.sql("""
                INSERT INTO audit_receipt (event_id, tenant_id, audit_type, change_id)
                VALUES (:event, :tenant, 'CHANGE', :change)
                """)
                .param("event", eventId)
                .param("tenant", change.tenantId())
                .param("change", change.id())
                .update();
    }

    private void notice(Change change, String action, @Nullable String previousId) {
        jdbc.sql("""
                INSERT INTO notice_dispatch
                    (change_id, tenant_id, reservation_id, version_id, change_no, action, first_requested_at, next_attempt_at)
                VALUES (:id, :tenant, :reservation, :version, :number, :action, :now, :retry)
                """)
                .param("id", change.id())
                .param("tenant", change.tenantId())
                .param("reservation", change.version().reservationId())
                .param("version", change.version().versionId())
                .param("number", change.number())
                .param("action", action)
                .param("now", change.at())
                .param("retry", change.at().plusMinutes(1))
                .update();
        String tenantName = jdbc.sql("SELECT tenant_name FROM tenant_snapshot WHERE tenant_id = :tenant")
                .param("tenant", change.tenantId())
                .query(String.class)
                .optional()
                .orElse(null);
        events.notice(change, action, previousId, tenantName);
    }

    record Change(
            String apiId,
            String tenantId,
            LocalVersion version,
            String action,
            long number,
            String id,
            OffsetDateTime at) {}
}
