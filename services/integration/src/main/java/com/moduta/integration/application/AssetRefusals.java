package com.moduta.integration.application;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.integration.application.ReceiveAssets.Manifest;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** F-ITG-01 E1 접수 전 거절과 상태 회복 확인. 파일 재전송은 게시자의 책임이다. */
@Service
@RequiredArgsConstructor
public class AssetRefusals {
    static final class RegistrationBlocked extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        RegistrationBlocked() {
            super("현재 지자체 자산 접수 불가");
        }
    }

    private final AssetPermission permission;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final com.moduta.common.core.number.BusinessNumbers numbers;
    private static final String WAITING = """
  target_kind='NOTICE' and stage_code='ASSET_PERMISSION' and resolved_at is null
  and registration_allowed_at is null and notice_expires_at>clock_timestamp()
  and notice_reason in ('UNAVAILABLE','INCOMPLETE','CONTRADICTION')
 """;

    public long check(Manifest m, String fingerprint) {
        verifyFingerprint(m, fingerprint);
        JsonNode data;
        try {
            data = permission.fetch();
        } catch (RemoteCallException ex) {
            Integer status = ex.getStatus();
            reject(m, fingerprint, status != null && status >= 400 && status < 500 ? "DENIED" : "UNAVAILABLE");
            throw ex;
        } catch (org.springframework.web.client.HttpClientErrorException ex) {
            reject(m, fingerprint, "DENIED");
            throw ex;
        } catch (org.springframework.web.client.RestClientException ex) {
            reject(m, fingerprint, "UNAVAILABLE");
            throw ex;
        }
        String reason = reason(data);
        if (reason != null) {
            if ("DENIED".equals(reason)) permission.apply(data);
            reject(m, fingerprint, reason);
            if ("DENIED".equals(reason)) throw new RegistrationBlocked();
            throw new IllegalStateException("현재 지자체 자산 접수 불가");
        }
        long change = permission.apply(data);
        if (change < 0) {
            reject(m, fingerprint, "STALE");
            throw new IllegalStateException("현재 지자체 자산 접수 불가");
        }
        return change;
    }

    @org.jspecify.annotations.Nullable
    String reason(JsonNode data) {
        if (data.path("tenantId").asString("").isBlank()) return "INCOMPLETE";
        if (!permission.region().equals(data.path("tenantId").asString(""))) return "WRONG_REGION";
        var flag = data.path("flags").path("isAssetRegistrationAllowed");
        String status = data.path("operationStatus").asString("");
        long applied = data.path("appliedNo").asLong(-1);
        var scheduled = data.path("reservation");
        if (scheduled.isObject()
                && (!scheduled.path("reservationNo").isIntegralNumber()
                        || !scheduled.path("flags").isObject()
                        || !java.util.Set.of("ENDED", "PAUSED")
                                .contains(scheduled.path("targetStatus").asString("")))) return "INCOMPLETE";
        if (!flag.isBoolean() || applied < 1 || data.path("latestChangeNo").asLong(-1) < applied) return "INCOMPLETE";
        try {
            var checked = OffsetDateTime.parse(data.path("checkedAt").asString(""));
            OffsetDateTime.parse(data.path("appliedAt").asString(""));
            var reservation = data.path("reservation");
            if (reservation.isObject())
                OffsetDateTime.parse(reservation.path("effectiveAt").asString(""));
            boolean due = "ENDED".equals(reservation.path("targetStatus").asString(""))
                    && !OffsetDateTime.parse(reservation.path("effectiveAt").asString(""))
                            .isAfter(checked);
            boolean expected = switch (status) {
                case "READY", "PAUSED", "ACTIVE" -> !due;
                case "REGISTERED", "ENDED" -> false;
                default -> throw new IllegalArgumentException();
            };
            if (expected != flag.asBoolean()) return "CONTRADICTION";
            return expected ? null : "DENIED";
        } catch (java.time.DateTimeException | IllegalArgumentException e) {
            return "INCOMPLETE";
        }
    }

    interface Bundle {
        String legacyOrgId();

        String kind();

        String bundleId();

        String sourceVersion();
    }

    private String bundle(Bundle m) {
        return String.join("/", m.legacyOrgId(), m.kind(), m.bundleId(), m.sourceVersion());
    }

    private String key(Bundle m) {
        return ReceiveAssets.digest(bundle(m).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void lock(Manifest m) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(?,0))")
                .param("ASSET_PERMISSION/" + bundle(m))
                .query((rs, i) -> true)
                .single();
    }

    private void verifyFingerprint(Manifest m, String fingerprint) {
        if (conflicts(m, fingerprint)) throw new IllegalStateException("동일 판 내용 충돌");
    }

    boolean conflicts(Bundle m, String fingerprint) {
        return jdbc.sql("""
            select exists(select 1 from exception_case where target_kind='NOTICE' and target_ref=?
              and stage_code='ASSET_PERMISSION' and occurrence_key=? and resolved_at is null
              and input_hash is distinct from ?)
            """)
                .params(m.bundleId(), key(m), fingerprint)
                .query(Boolean.class)
                .single();
    }

    private void reject(Manifest m, String fingerprint, String reason) {
        tx.executeWithoutResult(ignored -> {
            lock(m);
            verifyFingerprint(m, fingerprint);
            jdbc.sql("""
                insert into exception_case(exception_id,target_kind,target_ref,stage_code,occurrence_key,error_class,notice_reason,
                  action_status,bundle_ref,input_hash,last_notice_at,is_correction,opened_at,notice_expires_at)
                select ?,'NOTICE',?,'ASSET_PERMISSION',?,'ITG_INTAKE_DENIED',?,'CHECKING',?,?,clock_timestamp(),false,clock_timestamp(),?
                where not exists (select 1 from asset_submission
                  where legacy_org_id=? and kind=? and bundle_id=? and source_version=?)
                on conflict(target_kind,target_ref,stage_code,occurrence_key) where resolved_at is null
                do update set error_class=excluded.error_class,notice_reason=excluded.notice_reason,is_correction=false,last_notice_at=excluded.last_notice_at,registration_allowed_at=null
                where exception_case.input_hash=excluded.input_hash
                """)
                    .params(
                            numbers.nextUuid().toString(),
                            m.bundleId(),
                            key(m),
                            reason,
                            bundle(m),
                            fingerprint,
                            m.expiresAt(),
                            m.legacyOrgId(),
                            m.kind(),
                            m.bundleId(),
                            m.sourceVersion())
                    .update();
        });
    }

    public boolean waiting(Manifest m) {
        return jdbc.sql("select exists(select 1 from exception_case where target_ref=? and occurrence_key=? and "
                        + WAITING + ")")
                .params(m.bundleId(), key(m))
                .query(Boolean.class)
                .single();
    }

    public void accepted(Manifest m, String fingerprint) {
        lock(m);
        var previous =
                jdbc.sql("""
            update exception_case set action_status='RESOLVED',resolved_at=clock_timestamp()
            where target_kind='NOTICE' and target_ref=? and stage_code='ASSET_PERMISSION' and occurrence_key=?
              and resolved_at is null returning input_hash
            """).params(m.bundleId(), key(m)).query(String.class).optional();
        if (previous.isPresent() && !previous.get().equals(fingerprint)) throw new IllegalStateException("동일 판 내용 충돌");
    }

    public void recheck() {
        if (!jdbc.sql("select exists(select 1 from exception_case where " + WAITING + ")")
                .query(Boolean.class)
                .single()) return;
        var data = permission.fetch();
        String reason = reason(data);
        if (reason != null && !"DENIED".equals(reason)) return;
        long change = permission.apply(data);
        if (reason != null || change < 0) return;
        tx.executeWithoutResult(ignored -> recordRecovery(change));
    }

    void recordRecovery(long change) {
        permission.lock(change);
        jdbc.sql("update exception_case set registration_allowed_at=clock_timestamp() where " + WAITING)
                .update();
    }
}
