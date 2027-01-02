package com.moduta.notification.application.policynotice;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-06 약관·정책 변경 공지 자동 게시·내림 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ApplyPolicyNotice {
    private static final EventType<Reply> PROCESSED = new EventType<>("EV-NTF-01", 1, Reply.class);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final Outbox outbox;

    public record Command(
            String reservationId,
            String versionId,
            long changeNo,
            String action,
            @Nullable String tenantId,
            @Nullable Publication publication) {}

    public record Publication(String title, String body, OffsetDateTime effectiveAt, String documentRef) {}

    private record Step(String version, String action, String result) {}

    private record Reply(
            String reservationId,
            String versionId,
            long changeNo,
            String noticeAction,
            String result,
            @Nullable String tenantId,
            @Nullable String noticeId,
            String processedAt) {}

    @Transactional
    public void execute(Command request) {
        // 첫 요청 두 건에도 guard_publication과 같은 잠금을 잡고, 대기가 끝난 다음 문장에서 순서를 읽는다.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4001))")
                .param(request.reservationId())
                .query((rs, i) -> true)
                .single();
        if (jdbc.sql("""
            SELECT EXISTS(SELECT FROM policy_receipt WHERE reservation_id=? AND tenant_id IS DISTINCT FROM ?)
            """)
                .param(request.reservationId())
                .param(request.tenantId())
                .query(Boolean.class)
                .single()) {
            warnHold(request, "예약 관할 충돌");
            return;
        }
        var step = jdbc.sql("""
            SELECT version_id,action,result FROM policy_receipt
            WHERE reservation_id=? AND change_no=? AND tenant_id IS NOT DISTINCT FROM ?
            """)
                .params(request.reservationId(), request.changeNo())
                .param(request.tenantId())
                .query((rs, i) -> new Step(rs.getString(1), rs.getString(2), rs.getString(3)))
                .optional();
        if (step.isPresent()) {
            var existing = step.get();
            if (!existing.version().equals(request.versionId())
                    || !existing.action().equals(request.action())) {
                warnHold(request, "동일 순서의 버전·작업 충돌");
                return;
            }
            if (!"PENDING".equals(existing.result())) {
                reply(request);
                return;
            }
        }
        boolean stale = jdbc.sql("""
            SELECT EXISTS(SELECT FROM policy_receipt
              WHERE reservation_id=? AND change_no>? AND tenant_id IS NOT DISTINCT FROM ?)
            """)
                .params(request.reservationId(), request.changeNo())
                .param(request.tenantId())
                .query(Boolean.class)
                .single();
        var now = time.now().atOffset(KST);
        if (step.isEmpty()) {
            // 트리거가 과거 순서의 PENDING을 막으므로 처음 보는 과거 작업은 바로 IGNORED로 넣는다.
            jdbc.sql("""
                INSERT INTO policy_receipt(reservation_id,version_id,change_no,action,tenant_id,result,processed_at)
                VALUES (?,?,?,?,?,?,?)
                """)
                    .params(request.reservationId(), request.versionId(), request.changeNo(), request.action())
                    .param(request.tenantId())
                    .param(stale ? "IGNORED" : "PENDING")
                    .param(stale ? now : null)
                    .update();
        }
        if (stale) {
            if (step.isPresent()) finish(request, "IGNORED", null, now);
        } else {
            if (!"REMOVE".equals(request.action()) && request.publication() == null) {
                warnHold(request, "게시 정보 부족");
                return;
            }
            if (!publish(request, now)) return;
        }
        reply(request);
    }

    private static void warnHold(Command request, String reason) {
        log.warn("EV-POL-04 공지 반영 보류: 예약 {}, 순서 {}, 사유 {}", request.reservationId(), request.changeNo(), reason);
    }

    private boolean publish(Command request, OffsetDateTime now) {
        // E1. 내림과 새 글 저장을 함께 되돌릴 수 있어야 PENDING만 남겨 재요청으로 복구할 수 있다.
        return Boolean.TRUE.equals(template.execute((ConnectionCallback<Boolean>) connection -> {
            var before = connection.setSavepoint();
            try {
                if (!"PUBLISH".equals(request.action())) {
                    jdbc.sql("""
                        UPDATE notice SET status='REMOVED', removed_at=greatest(posted_at,?)
                        WHERE reservation_id=? AND change_no<? AND tenant_id IS NOT DISTINCT FROM ? AND status='POSTED'
                        """)
                            .params(now, request.reservationId(), request.changeNo())
                            .param(request.tenantId())
                            .update();
                }
                var publication = request.publication();
                String noticeId = publication == null ? null : post(request, publication, now);
                finish(request, "DONE", noticeId, now);
                return true;
            } catch (DataAccessException failure) {
                connection.rollback(before);
                log.warn(
                        "EV-POL-04 공지 반영 보류: 예약 {}, 순서 {}, 오류 {}",
                        request.reservationId(),
                        request.changeNo(),
                        failure.getClass().getSimpleName());
                return false;
            } finally {
                connection.releaseSavepoint(before);
            }
        }));
    }

    private String post(Command request, Publication publication, OffsetDateTime now) {
        var existing = jdbc.sql("""
            SELECT notice_id FROM notice WHERE reservation_id=? AND version_id=? AND change_no=?
              AND tenant_id IS NOT DISTINCT FROM ? AND status='POSTED'
            """)
                .params(request.reservationId(), request.versionId(), request.changeNo())
                .param(request.tenantId())
                .query(String.class)
                .optional();
        if (existing.isPresent()) return existing.get();
        String id = numbers.next();
        jdbc.sql("""
            INSERT INTO notice(notice_id,tenant_id,notice_type,title,body,audience,posted_at,status,
                               reservation_id,version_id,change_no,effective_at,document_ref)
            VALUES (?,?,?,?,?,'{}'::jsonb,?,'POSTED',?,?,?,?,?)
            """)
                .param(id)
                .param(request.tenantId())
                .params(
                        request.tenantId() == null ? "TERMS" : "POLICY",
                        publication.title(),
                        publication.body(),
                        now,
                        request.reservationId(),
                        request.versionId(),
                        request.changeNo(),
                        publication.effectiveAt(),
                        publication.documentRef())
                .update();
        return id;
    }

    private void finish(Command request, String result, @Nullable String id, OffsetDateTime now) {
        int changed = jdbc.sql("""
            UPDATE policy_receipt SET result=?,notice_id=?,processed_at=?
            WHERE reservation_id=? AND change_no=? AND tenant_id IS NOT DISTINCT FROM ? AND result='PENDING'
            """)
                .param(result)
                .param(id)
                .params(now, request.reservationId(), request.changeNo())
                .param(request.tenantId())
                .update();
        if (changed != 1) throw new IllegalStateException("공지 처리 중 보류 기록이 바뀌었습니다");
    }

    private void reply(Command request) {
        // DB가 보관한 정밀도로 최초 처리 시각을 읽어 재회신 때도 같은 값을 보낸다.
        var payload = jdbc.sql("""
            UPDATE policy_receipt SET replied_at=greatest(replied_at,processed_at,?)
            WHERE reservation_id=? AND change_no=? AND tenant_id IS NOT DISTINCT FROM ? AND result<>'PENDING'
            RETURNING result,notice_id,processed_at
            """)
                .params(time.now().atOffset(KST), request.reservationId(), request.changeNo())
                .param(request.tenantId())
                .query((rs, i) -> new Reply(
                        request.reservationId(),
                        request.versionId(),
                        request.changeNo(),
                        request.action(),
                        rs.getString("result"),
                        request.tenantId(),
                        rs.getString("notice_id"),
                        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                                rs.getTimestamp("processed_at").toInstant().atOffset(KST))))
                .single();
        var event = OutboxEvent.of(PROCESSED, "policy-notice-processed", request.reservationId(), payload);
        String tenant = request.tenantId();
        outbox.add(tenant == null ? event : event.withTenant(new TenantId(tenant)));
    }
}
