package com.moduta.account.application.profile;

import com.moduta.account.domain.AccountInputs;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-23 지자체 상태 변경 반영 P1. 인증된 근거를 전달받는 내부 처리로만 사용한다. */
@Service
@RequiredArgsConstructor
class ApplyNoticeApproval {
    private static final long MAX_NO = 9007199254740991L;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final JsonMapper json;

    record Scope(String tenantId, String migrationId, String legacyOrgId, long endAppliedNo) {}

    sealed interface Change permits Approval, Revocation, Confirmation {}

    // 두 담당자가 동일 범위·명단·대상·기한을 각각 확인한 전량 승인본. 외부 요청 DTO로 쓰지 않는다.
    record Approval(
            long listVersion,
            List<String> requestIds,
            String orgApprovalRef,
            String privacyCheckRef,
            Instant startsAt,
            Instant expiresAt,
            String orgName,
            String serviceName,
            String reason,
            String contact)
            implements Change {
        Approval {
            requestIds = requestIds.stream().sorted().toList();
        }

        boolean valid(Instant now) {
            return validRef(orgApprovalRef)
                    && validRef(privacyCheckRef)
                    && !orgApprovalRef.equals(privacyCheckRef)
                    && !requestIds.isEmpty()
                    && requestIds.stream().allMatch(ApplyNoticeApproval::validRef)
                    && new HashSet<>(requestIds).size() == requestIds.size()
                    && !orgName.isBlank()
                    && !serviceName.isBlank()
                    && !reason.isBlank()
                    && !contact.isBlank()
                    && startsAt.isBefore(expiresAt)
                    && now.isBefore(expiresAt);
        }
    }

    record Revocation() implements Change {}

    // 독립적인 최신 상태 확인 결과. 전달 불명·장애는 대조값과 기한 없이 반영한다.
    record Confirmation(@Nullable String hash, @Nullable Instant checkedUntil) implements Change {}

    enum Status {
        APPLIED,
        REPLAY,
        CONFIRMED,
        BLOCKED,
        UNKNOWN_SCOPE
    }

    record Receipt(
            Status status,
            long appliedNo,
            long seenNo,
            @Nullable String hash) {}

    private record State(
            long applied,
            long seen,
            @Nullable String hash,
            boolean ended,
            long version,
            boolean verified,
            @Nullable Instant checkedUntil) {}

    private static boolean validRef(@Nullable String ref) {
        return ref != null && !ref.isBlank() && ref.length() <= 40;
    }

    @Transactional
    public Receipt execute(Scope scope, long sequence, Change change) {
        // API-ACC-78과 같은 순서로 잠근다. 검증한 번호 집합과 안내 교체는 한 거래에서 처리한다.
        var state = jdbc.sql("""
            SELECT s.notice_no,s.notice_seen_no,s.notice_hash,
                   f.applied_no=? AND f.ended_at IS NOT NULL AND s.end_applied_no=f.applied_no,
                   s.list_version,s.list_status='VERIFIED',s.notice_checked_until
            FROM migration_scope s JOIN tenant_followup f USING(tenant_id)
            WHERE s.tenant_id=? AND s.migration_id=? AND s.legacy_org_id=?
            FOR UPDATE OF s FOR SHARE OF f
            """)
                .params(scope.endAppliedNo(), scope.tenantId(), scope.migrationId(), scope.legacyOrgId())
                .query((rs, n) -> new State(
                        rs.getLong(1),
                        rs.getLong(2),
                        rs.getString(3),
                        rs.getBoolean(4),
                        rs.getLong(5),
                        rs.getBoolean(6),
                        rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant()))
                .optional()
                .orElse(null);
        if (state == null) return new Receipt(Status.UNKNOWN_SCOPE, 0, 0, null);
        long applied = state.applied();
        long seen = state.seen();
        var now = time.now();
        if (sequence < 1 || sequence > MAX_NO || !state.ended()) return block(scope, applied, seen);
        seen = Math.max(seen, sequence);
        if (change instanceof Confirmation confirmation) {
            if (sequence != applied
                    || seen != applied
                    || state.hash() == null
                    || !state.hash().equals(confirmation.hash())
                    || confirmation.checkedUntil() == null
                    || !now.isBefore(confirmation.checkedUntil())
                    || !state.verified()) return block(scope, applied, seen);
            // 같은 대조의 재전송으로 확인 기한을 연장하지 않는다.
            var until = confirmation.checkedUntil();
            if (state.checkedUntil() != null && state.checkedUntil().isBefore(until)) until = state.checkedUntil();
            if (!now.isBefore(until)) return block(scope, applied, seen);
            return save(scope, Status.CONFIRMED, applied, seen, state.hash(), until);
        }
        String hash = AccountInputs.digest(json.writeValueAsString(List.of(scope, sequence, change)));
        if (sequence == applied && hash.equals(state.hash())) return new Receipt(Status.REPLAY, applied, seen, hash);
        if (sequence != applied + 1) return block(scope, applied, seen);
        // 누락 구간을 채우는 중에는 과거 승인을 복원하지 않는다. 새 순번의 전량 승인과 재대조가 필요하다.
        if (sequence <= state.seen()) return block(scope, sequence, seen);
        clear(scope);
        if (change instanceof Approval approval
                && (!state.verified()
                        || state.version() != approval.listVersion()
                        || !approval.valid(now)
                        || !install(scope, sequence, approval))) {
            return save(scope, Status.BLOCKED, sequence, seen, null, null);
        }
        return save(scope, Status.APPLIED, sequence, seen, hash, null);
    }

    private void clear(Scope scope) {
        jdbc.sql("""
            DELETE FROM migration_guidance g USING migration_request r
            WHERE g.tenant_id=? AND r.tenant_id=g.tenant_id AND r.migration_id=? AND g.request_id=r.request_id
            """).params(scope.tenantId(), scope.migrationId()).update();
    }

    private Receipt block(Scope scope, long applied, long seen) {
        clear(scope);
        return save(scope, Status.BLOCKED, applied, seen, null, null);
    }

    private Receipt save(
            Scope scope, Status status, long applied, long seen, @Nullable String hash, @Nullable Instant until) {
        jdbc.sql("""
            UPDATE migration_scope SET notice_no=?,notice_seen_no=?,notice_hash=?,notice_checked_until=?
            WHERE tenant_id=? AND migration_id=?
            """)
                .param(applied)
                .param(seen)
                .param(hash)
                .param(until == null ? null : Timestamp.from(until))
                .param(scope.tenantId())
                .param(scope.migrationId())
                .update();
        return new Receipt(status, applied, seen, hash);
    }

    private boolean install(Scope scope, long sequence, Approval a) {
        // 제출 번호는 모두 대조하되 같은 원 등록에 매핑된 여러 번호는 안내 한 건으로 만든다.
        return jdbc.sql("""
            WITH targets AS (
                SELECT m.request_id,coalesce(r.original_request_id,m.request_id) AS root_id,x.submitted
                FROM guidance_member m JOIN migration_request r USING(tenant_id,migration_id,request_id)
                CROSS JOIN LATERAL jsonb_array_elements_text(
                    coalesce(nullif(to_jsonb(m)->'submitted_ids','null'::jsonb),jsonb_build_array(m.request_id))) x(submitted)
                WHERE m.tenant_id=:tenant AND m.migration_id=:migration AND x.submitted=ANY(:ids)
            )
            INSERT INTO migration_guidance(request_id,tenant_id,legacy_org_id,org_name,service_name,ended_at,
                reason,contact,expires_at,notice_no,notice_list_version,notice_end_no,org_approval_ref,privacy_check_ref,starts_at)
            SELECT t.request_id,f.tenant_id,:org,:name,:service,f.ended_at,:reason,:contact,:expires,
                :seq,:version,:end,:orgRef,:privacyRef,:starts
            FROM (SELECT DISTINCT ON (root_id) request_id FROM targets
                  ORDER BY root_id,(request_id=root_id) DESC,request_id) t CROSS JOIN tenant_followup f
            WHERE f.tenant_id=:tenant AND (SELECT count(DISTINCT submitted) FROM targets)=:count
              AND (SELECT count(*) FROM targets)=:count
            """)
                        .param("tenant", scope.tenantId())
                        .param("migration", scope.migrationId())
                        .param("org", scope.legacyOrgId())
                        .param("end", scope.endAppliedNo())
                        .param("seq", sequence)
                        .param("version", a.listVersion())
                        .param("ids", new SqlArrayValue("text", a.requestIds().toArray()))
                        .param("count", a.requestIds().size())
                        .param("orgRef", a.orgApprovalRef())
                        .param("privacyRef", a.privacyCheckRef())
                        .param("starts", Timestamp.from(a.startsAt()))
                        .param("expires", Timestamp.from(a.expiresAt()))
                        .param("name", a.orgName())
                        .param("service", a.serviceName())
                        .param("reason", a.reason())
                        .param("contact", a.contact())
                        .update()
                > 0;
    }
}
