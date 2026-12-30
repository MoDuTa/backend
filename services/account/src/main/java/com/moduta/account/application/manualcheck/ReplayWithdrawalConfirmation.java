package com.moduta.account.application.manualcheck;

import static com.moduta.account.application.staff.StaffContacts.requestId;
import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;
import static com.moduta.account.domain.AccountError.ACC_MANUAL_CHECK_NOT_FOUND;

import com.moduta.account.application.staff.StaffAccess;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-26 시민 탈퇴 결과 재확인 A1. 배정된 충돌 건에서 최초 확정 통지만 다시 보낸다. */
@Service
@RequiredArgsConstructor
public class ReplayWithdrawalConfirmation {
    private final StaffAccess access;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final Outbox outbox;
    private final ManualCheckAudit audit;

    public record Result(
            String result,
            String withdrawalRequestId,
            @Nullable OffsetDateTime confirmedAt,
            @Nullable UUID eventId,
            String manualCheckId,
            String manualCheckStatus) {}

    private record Confirmation(String userId, String withdrawalRequestId, OffsetDateTime confirmedAt) {}

    private record RegionalConfirmation(
            String userId, String withdrawalRequestId, OffsetDateTime confirmedAt, List<String> accountRequestIds) {}

    @Transactional
    public Result execute(
            StaffActor actor, String withdrawalRequestId, String userId, String evidenceRef, String reason) {
        access.require(actor, "ACCOUNT_OPERATOR");
        String id = requestId(withdrawalRequestId);
        String member = requestId(userId);
        if (evidenceRef.isBlank() || !evidenceRef.matches("[^\\p{Cntrl}]{1,80}")) throw ACC_INVALID_REQUEST.failure();
        String validatedReason = ManualCheckReason.validate(reason);

        // 등록·배정과 같은 순서로 원 요청을 먼저 잠근다. 배정 변경 대기가 끝난 뒤에도 본인 건이어야 한다.
        var original = jdbc.sql("""
                SELECT account_id, confirmed_at FROM withdrawal_request
                WHERE withdrawal_id=? AND status='CONFIRMED' FOR SHARE
                """)
                .param(id)
                .query((r, n) -> new Confirmation(
                        r.getString("account_id"), id, ManualCheckSummary.time(r.getTimestamp("confirmed_at"))))
                .optional()
                .orElseThrow(ACC_MANUAL_CHECK_NOT_FOUND::failure);
        String check = jdbc.sql("""
                SELECT manual_check_id FROM manual_check
                WHERE withdrawal_id=? AND kind='WITHDRAWAL_CONFLICT' AND status='OPEN' AND assignee_id=?
                FOR UPDATE
                """)
                .params(id, actor.id())
                .query(String.class)
                .optional()
                .orElseThrow(ACC_MANUAL_CHECK_NOT_FOUND::failure);

        Instant now = time.now();
        Timestamp checkedAt = Timestamp.from(now);
        if (!original.userId().equals(member)) {
            jdbc.sql("""
                    UPDATE manual_check SET recheck_count=recheck_count+1, last_checked_at=?, last_result='HELD'
                    WHERE manual_check_id=?
                    """).params(checkedAt, check).update();
            audit.record(
                    actor, "WITHDRAWAL_CONFIRM_REPLAYED", check, original.userId(), null, "HELD", validatedReason, now);
            return new Result("HELD", id, null, null, check, "OPEN");
        }

        UUID eventId = publish(original, now);
        jdbc.sql("""
                INSERT INTO withdrawal_replay(withdrawal_id,operator_id,evidence_ref,event_id,created_at)
                VALUES (?,?,?,?,?)
                """)
                .params(id, actor.id(), evidenceRef.strip(), eventId, checkedAt)
                .update();
        jdbc.sql("""
                UPDATE manual_check SET recheck_count=recheck_count+1, last_checked_at=?, last_result='REPLAYED',
                    status='CLOSED', close_reason='REPLAYED', closed_at=? WHERE manual_check_id=?
                """).params(checkedAt, checkedAt, check).update();
        audit.record(actor, "WITHDRAWAL_CONFIRM_REPLAYED", check, original.userId(), null, validatedReason, now);
        return new Result("REPLAYED", id, original.confirmedAt(), eventId, check, "CLOSED");
    }

    private UUID publish(Confirmation original, Instant now) {
        UUID eventId = outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-04", 1, Confirmation.class),
                        "withdrawal-confirmed",
                        original.userId(),
                        original)
                .withOccurredAt(now));

        // 파기 뒤에도 최초 탈퇴 요청에 묶인 지역별 참조만 사용한다(D-ACC-51).
        jdbc.sql("""
                SELECT tenant_id,account_request_ids FROM withdrawal_region_refs
                WHERE withdrawal_id=? ORDER BY tenant_id
                """)
                .param(original.withdrawalRequestId())
                .query((r, n) -> {
                    String tenant = r.getString("tenant_id");
                    var refs = (String[]) r.getArray("account_request_ids").getArray();
                    var payload = new RegionalConfirmation(
                            original.userId(), original.withdrawalRequestId(), original.confirmedAt(), List.of(refs));
                    return OutboxEvent.of(
                                    new EventType<>("EV-ACC-04", 1, RegionalConfirmation.class),
                                    "withdrawal-confirmed-region-" + tenant,
                                    original.userId(),
                                    payload)
                            .withTenant(new TenantId(tenant))
                            .withOccurredAt(now);
                })
                .list()
                .forEach(outbox::add);
        return eventId;
    }
}
