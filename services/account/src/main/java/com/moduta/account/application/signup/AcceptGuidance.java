package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.PrecheckMigration.valid;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.AccountError;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.idempotency.*;
import java.sql.Timestamp;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-23 지자체 상태 변경 반영 P1. 종료 안내 명단과 최초 인수 증빙은 따로 관리한다. */
@Service
@RequiredArgsConstructor
public class AcceptGuidance {
    private static final String API = "API-ACC-78";
    private static final long MAX_NUMBER = 9007199254740991L;

    private final JdbcClient jdbc;
    private final IdempotentExecutor idem;
    private final JsonMapper json;
    private final DatabaseTime time;
    private final CloseMigration close;
    private final TransactionTemplate tx;

    public record Command(
            long endAppliedNo,
            String legacyOrgId,
            String migrationRef,
            long listVersion,
            String totalCount,
            List<String> accountRequestIds) {}

    public record Result(
            String tenantId,
            long endAppliedNo,
            String legacyOrgId,
            String migrationRef,
            long listVersion,
            String receivedCount,
            List<String> accountRequestIds,
            boolean isVerified) {}

    public Result execute(IdempotencyKey key, Command command) {
        var region = key.tenantId();
        if (region == null
                || !key.actor().equals(new RequestActor(RequestActor.Type.SERVICE, region.value() + ".integration")))
            throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        var c = normalize(command);
        IdempotentResponse response;
        try {
            response = idem.execute(API, key, c, () -> accept(key, region.value(), c));
        } catch (BusinessException error) {
            tx.executeWithoutResult(ignored -> {
                if (error.getErrorCode().name().equals("ACC_KEY_CONFLICT"))
                    holdConflictingVersion(region.value(), c, false);
                suspendOldNotice(region.value(), c);
            });
            throw error;
        }
        // 저장한 성공 응답은 JSON으로 재생한다. 최초 접수는 잠금 안에서만 비교한다.
        if (response.body() instanceof tools.jackson.databind.JsonNode) suspendOldNotice(region.value(), c);
        if (response.body() instanceof AccountError error) throw error.failure();
        return json.convertValue(response.body(), Result.class);
    }

    private void suspendOldNotice(String tenant, Command c) {
        jdbc.sql("""
            UPDATE migration_scope SET notice_hash=NULL,notice_checked_until=NULL
            WHERE tenant_id=? AND migration_id=? AND legacy_org_id=? AND end_applied_no=?
              AND list_version>? AND notice_hash IS NOT NULL
            """)
                .params(tenant, c.migrationRef(), c.legacyOrgId(), c.endAppliedNo(), c.listVersion())
                .update();
    }

    private static Command normalize(Command c) {
        if (!valid(c.legacyOrgId())
                || !valid(c.migrationRef())
                || c.endAppliedNo() < 1
                || c.endAppliedNo() > MAX_NUMBER
                || c.listVersion() < 1
                || c.listVersion() > MAX_NUMBER
                || c.totalCount() == null
                || !c.totalCount().matches("[0-9]+")
                || c.accountRequestIds() == null
                || c.accountRequestIds().stream().anyMatch(id -> !valid(id))) throw ACC_INVALID_REQUEST.failure();
        // 중복은 제거하지 않는다. DB가 전체 건수와 고유 건수를 대조해 충돌을 기록한다.
        return new Command(
                c.endAppliedNo(),
                c.legacyOrgId(),
                c.migrationRef(),
                c.listVersion(),
                c.totalCount(),
                c.accountRequestIds().stream().sorted().toList());
    }

    private IdempotentResponse accept(IdempotencyKey key, String tenant, Command c) {
        var ended = jdbc.sql("""
                SELECT f.ended_at IS NOT NULL FROM migration_scope s JOIN tenant_followup f USING(tenant_id)
                WHERE s.tenant_id=? AND s.legacy_org_id=? AND s.migration_id=?
                FOR UPDATE OF s FOR SHARE OF f
                """)
                .params(tenant, c.legacyOrgId(), c.migrationRef())
                .query(Boolean.class)
                .optional();
        if (ended.isEmpty()) return reject(key, ACC_MIGRATION_SCOPE_MISMATCH);
        if (!ended.get()) throw ACC_TENANT_NOT_ENDED.failure();
        long count;
        try {
            count = Long.parseLong(c.totalCount());
        } catch (NumberFormatException e) {
            holdConflictingVersion(tenant, c, true);
            return reject(key, ACC_GUIDANCE_CONFLICT);
        }

        var status = jdbc.sql("SELECT accept_guidance(?,?,?,?,?,?,?)")
                .params(
                        tenant,
                        c.legacyOrgId(),
                        c.migrationRef(),
                        c.endAppliedNo(),
                        c.listVersion(),
                        count,
                        new SqlArrayValue("text", c.accountRequestIds().toArray()))
                .query(String.class)
                .single();
        switch (status) {
            case "END_MISMATCH", "SCOPE_MISMATCH" -> {
                return reject(key, ACC_MIGRATION_SCOPE_MISMATCH);
            }
            case "STALE" -> {
                suspendOldNotice(tenant, c);
                return reject(key, ACC_GUIDANCE_CONFLICT);
            }
            case "CONFLICT" -> {
                return reject(key, ACC_GUIDANCE_CONFLICT);
            }
            case "VERIFIED" -> closePending(tenant, c.migrationRef());
            case "PENDING" -> {
                /* 같은 키로 재확인한다. */
            }
            default -> throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
        var members = jdbc.sql("""
                SELECT jsonb_array_elements_text(coalesce(submitted_ids,jsonb_build_array(request_id))) AS submitted
                FROM guidance_member WHERE tenant_id=? AND migration_id=? ORDER BY submitted
                """)
                .params(tenant, c.migrationRef())
                .query(String.class)
                .list();
        boolean verified = status.equals("VERIFIED");
        var result = new Result(
                tenant,
                c.endAppliedNo(),
                c.legacyOrgId(),
                c.migrationRef(),
                c.listVersion(),
                Integer.toString(c.accountRequestIds().size()),
                members,
                verified);
        return verified ? IdempotentResponse.confirmed(200, result) : IdempotentResponse.temporary(200, result);
    }

    // 공통 실행기는 예외를 던지면 명단까지 롤백한다. 선점한 키에 최종 거절을 함께 저장하고 커밋 후 던진다.
    private IdempotentResponse reject(IdempotencyKey key, AccountError error) {
        if (jdbc.sql("""
                UPDATE idempotency_key SET response_status=409, response_body=jsonb_build_object('code',?::text,'message',?::text)
                WHERE api_id=? AND actor_type='SERVICE' AND actor_id=? AND idempotency_key=? AND response_status IS NULL
                """)
                        .params(
                                error.name(),
                                error.getMessage(),
                                API,
                                key.actor().id(),
                                key.value())
                        .update()
                != 1) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        return IdempotentResponse.temporary(409, error);
    }

    // 같은 키의 다른 본문은 공통 규격으로 거절한다. 이미 접수한 최신 판의 내용까지 다르면
    // 최초 응답은 그대로 두고 API-ACC-77에서 읽는 검증 상태만 보류한다.
    // bigint로 표현할 수 없는 건수는 일치할 수 없다. 이때는 실제 고유 수와 수신 판을 충돌로 남긴다.
    private void holdConflictingVersion(String tenant, Command c, boolean overflow) {
        var changed = jdbc.sql("""
            WITH submitted AS (
                SELECT count(DISTINCT v) AS unique_count,
                       encode(sha256(convert_to(coalesce(json_agg(v ORDER BY v COLLATE "C")::text,'[]'),'UTF8')),'hex') AS fingerprint
                FROM unnest(CAST(:ids AS text[])) x(v))
            UPDATE migration_scope s SET list_status='CONFLICT',verified_at=NULL,
                end_applied_no=:end,list_version=:version,total_count=submitted.unique_count,list_hash=submitted.fingerprint
            FROM submitted
            WHERE s.tenant_id=:tenant AND s.legacy_org_id=:org AND s.migration_id=:migration AND s.list_status<>'PURGED'
              AND (s.end_applied_no IS NULL OR s.end_applied_no=:end)
              AND EXISTS (SELECT FROM tenant_followup f WHERE f.tenant_id=s.tenant_id
                          AND f.ended_at IS NOT NULL AND f.applied_no=:end)
              AND ((:overflow AND coalesce(s.list_version,0)<:version)
                OR (s.list_version=:version AND s.list_status<>'CONFLICT'
                      AND (s.total_count::text<>:count OR s.list_hash<>submitted.fingerprint)))
            """)
                .param("ids", new SqlArrayValue("text", c.accountRequestIds().toArray()))
                .param("end", c.endAppliedNo())
                .param("version", c.listVersion())
                .param("tenant", tenant)
                .param("org", c.legacyOrgId())
                .param("migration", c.migrationRef())
                .param("overflow", overflow)
                .param("count", c.totalCount().replaceFirst("^0+(?!$)", ""))
                .update();
        if (changed == 1)
            jdbc.sql("DELETE FROM guidance_member WHERE tenant_id=? AND migration_id=?")
                    .params(tenant, c.migrationRef())
                    .update();
    }

    private void closePending(String tenant, String migration) {
        // F-ACC-30·32 및 만료 처리와 같은 계정 → 원천 → 요청 순서. 명단에 없는 대기 건도 정리한다.
        jdbc.sql("""
                SELECT account_id FROM account WHERE status='FIRST_LOGIN' AND account_id IN (
                    SELECT account_id FROM migration_request WHERE tenant_id=? AND migration_id=? AND status='REGISTERED')
                ORDER BY account_id FOR UPDATE
                """).params(tenant, migration).query(String.class).list();

        record Source(String id, @Nullable String owner, boolean expired) {}
        var sources = jdbc.sql("""
                SELECT s.source_id,s.account_id,clock_timestamp()>=migration_deadline(f.service_opened_at,s.retention_years)
                FROM migration_source s JOIN tenant_followup f USING(tenant_id)
                WHERE s.tenant_id=:tenant AND NOT s.is_closed
                  AND (s.account_id IS NULL OR EXISTS (
                      SELECT FROM account a WHERE a.account_id=s.account_id AND a.status='FIRST_LOGIN'))
                  AND s.source_id IN (
                      SELECT source_id FROM migration_request WHERE tenant_id=:tenant AND migration_id=:migration
                        AND (status IN ('REGISTERED','WAITING') OR (status='HELD' AND hold_reason IS NOT NULL))
                      UNION ALL SELECT source_id FROM migration_receipt WHERE tenant_id=:tenant AND migration_id=:migration
                        AND first_result='HELD' AND closed_at IS NULL)
                  AND NOT EXISTS (SELECT FROM migration_request r WHERE r.tenant_id=s.tenant_id AND r.source_id=s.source_id
                        AND r.migration_id<>:migration AND r.status IN ('REGISTERED','WAITING','HELD'))
                ORDER BY s.source_id FOR UPDATE OF s
                """)
                .param("tenant", tenant)
                .param("migration", migration)
                .query((rs, n) -> new Source(rs.getString(1), rs.getString(2), rs.getBoolean(3)))
                .list();
        var now = time.now();
        var owners = new TreeSet<String>();
        var ids = new ArrayList<String>();
        for (var source : sources) {
            // F-ACC-24. 명단이 늦어져 기한이 먼저 지났으면 최초 종료 유형과 시각까지 만료 기준을 따른다.
            if (source.expired()) {
                close.expire(tenant, source.id());
                continue;
            }
            ids.add(source.id());
            if (source.owner() != null) owners.add(source.owner());
        }
        if (ids.isEmpty()) return;
        jdbc.sql("""
                UPDATE migration_request r SET status='CLOSED',close_reason='TENANT_ENDED',closed_at=?,
                    hold_reason=NULL,held_at=NULL
                WHERE tenant_id=? AND migration_id=? AND source_id=ANY(?) AND (
                    (status IN ('WAITING','HELD') AND account_id IS NULL)
                    OR (status='REGISTERED' AND EXISTS (
                        SELECT FROM account a WHERE a.account_id=r.account_id AND a.status='FIRST_LOGIN')))
                """)
                .params(Timestamp.from(now), tenant, migration, new SqlArrayValue("text", ids.toArray()))
                .update();

        // F-ACC-29 P2. 종전 등록에 접수 기록이 없으면 대조값 파기 전에 확인한 중복 접수의 근거만 보존한다.
        jdbc.sql("""
                INSERT INTO migration_receipt(tenant_id,migration_id,request_id,source_id,check_id,
                        member_ref_hash,first_result,first_reason)
                SELECT r.tenant_id,r.migration_id,r.request_id,r.source_id,r.check_id,
                        m.member_ref_hash,r.first_result,r.first_reason
                FROM migration_request r JOIN migration_match m USING(tenant_id,source_id,check_id,input_hash)
                WHERE r.tenant_id=? AND r.migration_id=? AND r.source_id=ANY(?)
                  AND r.close_reason='TENANT_ENDED' AND r.original_request_id IS NULL
                  AND NOT EXISTS (SELECT FROM migration_receipt saved WHERE saved.request_id=r.request_id)
                  AND EXISTS (SELECT FROM migration_receipt h WHERE h.tenant_id=r.tenant_id
                      AND h.migration_id=r.migration_id AND h.source_id=r.source_id AND h.check_id=r.check_id
                      AND h.request_id<>r.request_id AND h.member_ref_hash=m.member_ref_hash)
                ON CONFLICT (request_id) DO NOTHING
                """)
                .params(tenant, migration, new SqlArrayValue("text", ids.toArray()))
                .update();

        // 접수만 기록된 보류 건도 닫는다. 계정 없는 원천은 나중에 계정 파기로 정리할 수 없다.
        jdbc.sql("""
                UPDATE migration_source SET is_closed=true,legacy_member_cipher=NULL
                WHERE tenant_id=? AND source_id=ANY(?) AND account_id IS NULL
                """).params(tenant, new SqlArrayValue("text", ids.toArray())).update();
        jdbc.sql("""
                UPDATE migration_request SET check_id=NULL,input_hash=NULL
                WHERE tenant_id=? AND migration_id=? AND source_id=ANY(?) AND account_id IS NULL AND status='CLOSED'
                """)
                .params(tenant, migration, new SqlArrayValue("text", ids.toArray()))
                .update();
        jdbc.sql("""
                DELETE FROM migration_match m USING migration_source s
                WHERE s.tenant_id=? AND s.source_id=ANY(?) AND s.account_id IS NULL AND s.is_closed
                  AND (m.tenant_id,m.source_id)=(s.tenant_id,s.source_id)
                """).params(tenant, new SqlArrayValue("text", ids.toArray())).update();
        for (var owner : owners) {
            if (jdbc.sql("""
                    SELECT EXISTS(SELECT FROM account a WHERE a.account_id=? AND a.status='FIRST_LOGIN'
                        AND NOT EXISTS(SELECT FROM migration_request r WHERE r.account_id=a.account_id AND r.status<>'CLOSED'))
                    """).param(owner).query(Boolean.class).single()) close.purgeAccount(owner, now);
        }
    }
}
