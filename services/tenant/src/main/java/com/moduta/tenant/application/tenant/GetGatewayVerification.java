package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.tenant.dto.GatewayVerificationResult;
import com.moduta.tenant.domain.tenant.GatewayVerificationEvidence;
import com.moduta.tenant.domain.tenant.RentalHandoverChecks;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;

/** F-TNT-12 정리 확인. 실제 종료·Rental 확인·Gateway 완료 증빙을 같은 시점의 Tenant DB에서 읽는다. */
@Service
@RequiredArgsConstructor
public class GetGatewayVerification {
    private final JdbcClient jdbc;
    private final RentalHandoverChecks checks;
    private final GatewayVerificationEvidence evidence;
    private final DatabaseTime clock;

    private record Scope(@Nullable Long endAppliedNo) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 3)
    public GatewayVerificationResult execute(String tenantId) {
        TenantRegistration.id(tenantId);
        var scope = jdbc.sql("""
                SELECT h.applied_no FROM tenant t LEFT JOIN status_history h
                  ON h.tenant_id=t.tenant_id AND h.applied_no=t.applied_status_change_no
                  AND h.operation_status='ENDED' AND t.operation_status='ENDED'
                WHERE t.tenant_id=?
                """)
                .param(tenantId)
                .query((rs, n) -> new Scope(rs.getObject("applied_no", Long.class)))
                .optional()
                .orElseThrow(TNT_TENANT_NOT_FOUND::failure);
        var end = scope.endAppliedNo();
        var now = clock.now();
        var result = GatewayVerificationResult.builder()
                .tenantId(tenantId)
                .endAppliedNo(end)
                .checkedAt(now);
        if (end == null) return result.build();

        // 등록 취소나 EV-INF-04만으로는 별도 미배포 증빙을 대신할 수 없다.
        RentalHandoverChecks.Row row;
        try {
            var current = checks.current(tenantId, end, false);
            if (current.isEmpty()) return result.build();
            row = current.get();
        } catch (JacksonException ex) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
        var check = row.check();
        var last = row.last();
        if (last != null) {
            result.rentalCheckedAt(check.rentalCheckedAt())
                    .hasLinkedRides(last.hasLinkedRides())
                    .hasViewableRides(last.hasViewableRides());
        }
        if (!check.freshAt(now)) return result.refreshAfterResponse(check).build();
        var v = check.verification();
        if (v == null) return result.build();
        result.verifyRound(v.verifyRound());
        if (!check.usableAt(now)) return result.build();

        String type;
        if (v.sourceCount() == 0) {
            if (v.hasLinkedRides()) return result.build();
            type = "ZERO_HISTORY";
        } else if (!v.hasLinkedRides()) {
            type = "WITHDRAWN_ONLY";
        } else {
            type = v.hasViewableRides() ? "WITH_HISTORY" : "EXPIRED_ONLY";
        }

        var completions = evidence.latest(tenantId, end, v.verifyRound());
        if (completions.isEmpty()) {
            // 첫 판정의 false/null은 인프라 협의안이다.
            return result.verificationType(type).historyAccessChanged(false).build();
        }
        var latest = completions.getFirst();
        if (v.switchedAt() == null
                || latest.firstPodCheck().isBefore(v.switchedAt())
                || latest.verifiedAt().isAfter(now)
                || (completions.size() > 1
                        && latest.verifiedAt().equals(completions.get(1).verifiedAt()))) {
            return result.build();
        }
        if (type.equals(latest.type()))
            return result.verificationType(type).historyAccessChanged(false).build();
        // Rental 확인보다 나중에 완료된 증빙의 변경 여부는 이전 상태로 판정할 수 없다.
        if (check.rentalCheckedAt() == null || latest.verifiedAt().isAfter(check.rentalCheckedAt()))
            return result.build();
        // 같은 차수의 원본 건수·검증 당시 연결은 불변이다. 상충하는 보고를 탈퇴·기간 경과로 단정하지 않는다.
        if (!"WITH_HISTORY".equals(latest.type()) || !"EXPIRED_ONLY".equals(type)) return result.build();
        return result.verificationType(type)
                .historyAccessChanged(true)
                .affectedEvidenceId(latest.evidenceId())
                .build();
    }
}
