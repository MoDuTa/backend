package com.moduta.tenant.domain.tenant;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.jspecify.annotations.Nullable;

/** F-TNT-12 정리 확인. 현재 종료 건의 증빙 한 건이며 철거 승인과 별개다. */
public record GatewayEvidence(
        long gatewayCheckId,
        Key key,
        boolean consistentWithTenantRecords,
        @Nullable Completion completion,
        @Nullable Invalidation invalidation) {
    public record Key(
            String tenantId,
            long endAppliedNo,
            String evidenceId,
            @Nullable Long verifyRound) {}

    public enum Type {
        WITH_HISTORY(200, null),
        ZERO_HISTORY(404, "RNT_RIDE_NOT_FOUND"),
        WITHDRAWN_ONLY(404, "RNT_RIDE_NOT_FOUND"),
        EXPIRED_ONLY(404, "RNT_RIDE_NOT_FOUND"),
        NEVER_DEPLOYED(409, "RNT_DETAIL_NOT_SWITCHED");

        public final int status;
        public final @Nullable String responseCode;

        Type(int status, @Nullable String code) {
            this.status = status;
            this.responseCode = code;
        }
    }

    public enum Reason {
        CONFIG_CHANGED,
        ROLLBACK,
        POD_REPLACED,
        HISTORY_ACCESS_CHANGED
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Pod(
            String podUid,
            String configVersion,
            int regionalDetailStatus,
            int regionalForwardCount,
            boolean centralRouteVerified,
            int centralDetailStatus,
            @Nullable String centralResponseCode,
            boolean otherTenantsPassed,
            String checkedAt) {
        public Pod {
            checkedAt = OffsetDateTime.parse(checkedAt).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        }
    }

    public sealed interface Report permits Completion, Invalidation {}

    public record Completion(
            Type type,
            String observationId,
            @Nullable String deploymentEvidenceId,
            List<Pod> results,
            Instant verifiedAt)
            implements Report {
        public Completion {
            results = List.copyOf(results);
            // 개별 시각과의 선후 비교를 마친 뒤 PostgreSQL timestamptz와 같은 정밀도로 대조한다.
            verifiedAt = verifiedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }

    public record Invalidation(Reason reason, Instant invalidatedAt) implements Report {}

    /** 판정 시점에 사용 가능한 Rental 확인 기록과 유형 판정 결과 또는 별도로 입증한 등록 취소·미배포 근거. */
    public record Basis(
            String tenantId,
            long endAppliedNo,
            Type type,
            @Nullable Long verifyRound,
            @Nullable String deploymentEvidenceId) {}

    /** 현재 대상과 승인 설정, 요청별 실제 처리를 독립적으로 확인한 결과. EV-INF-04로 만들지 않는다. */
    public record Observation(
            Key key, String observationId, String approvedVersion, Set<Pod> results, Instant verifiedAt) {
        public Observation {
            results = Set.copyOf(results);
            verifiedAt = verifiedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }

    public boolean matches(@Nullable Basis basis, @Nullable Observation observed) {
        if (!consistentWithTenantRecords
                || invalidation != null
                || completion == null
                || basis == null
                || observed == null) return false;
        if (!key.tenantId().equals(basis.tenantId())
                || key.endAppliedNo() != basis.endAppliedNo()
                || completion.type() != basis.type()
                || !Objects.equals(key.verifyRound(), basis.verifyRound())
                || !Objects.equals(completion.deploymentEvidenceId(), basis.deploymentEvidenceId())) return false;
        if (basis.type() == Type.NEVER_DEPLOYED && basis.deploymentEvidenceId() == null) return false;
        return matchesObservation(observed);
    }

    /** 관측 대조만 저장한다. 승인 직전의 Rental 재조회와 유형 판정은 별도다. */
    public boolean matchesObservation(Observation observed) {
        return completion != null
                && invalidation == null
                && key.equals(observed.key())
                && completion.observationId().equals(observed.observationId())
                && completion.verifiedAt().equals(observed.verifiedAt())
                && observed.results().size() == 2
                && observed.results().containsAll(completion.results())
                && completion.results().stream().allMatch(p -> p.configVersion().equals(observed.approvedVersion()));
    }
}
