package com.moduta.statistics.application.recon;

import com.moduta.common.core.error.BusinessException;
import com.moduta.statistics.application.recon.dto.ReconScopeResult;
import com.moduta.statistics.application.recon.dto.ReconScopeResult.SourceReconScopeResult;
import com.moduta.statistics.domain.StatisticsErrorCode;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import com.moduta.statistics.domain.recon.ReconRepository;
import com.moduta.statistics.domain.recon.ReconRepository.ReconScopeRow;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-STT-04 일 1회 실제 기록 대조·보정 E3(API-STT-03) 대조 마감 결과 조회.
 *
 * <p>외부 호출이나 대조 실행 없이 {@code recon_scope}와 {@code recon_pending}에 저장된 값만 반환한다(D-STT-18).
 */
@Service
@RequiredArgsConstructor
public class GetReconScope {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final TenantCopyRepository tenantCopyRepository;
    private final ReconRepository reconRepository;

    @Transactional(readOnly = true)
    public ReconScopeResult execute(String tenantId) {
        if (tenantId == null || !tenantId.matches("[0-9]{3}")) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
        }
        if (tenantCopyRepository.findSnapshot(tenantId).isEmpty()) {
            throw new BusinessException(StatisticsErrorCode.STT_TENANT_NOT_FOUND);
        }

        List<ReconScopeRow> rows = reconRepository.findScopesByTenant(tenantId);
        int pendingCount = reconRepository.countPendingByTenant(tenantId);

        List<SourceReconScopeResult> sources = rows.stream()
                .map(row -> SourceReconScopeResult.builder()
                        .sourceService(row.sourceService())
                        .scopeStatus(row.scopeStatus())
                        .closingDate(row.closingDate())
                        .lastDoneDate(row.lastDoneDate())
                        .pendingCount(pendingCount)
                        .closedAt(toKstOffset(row.closedAt()))
                        .build())
                .toList();

        boolean allCompleted = pendingCount == 0
                && rows.stream()
                        .anyMatch(row -> ReconRepository.SOURCE_RENTAL.equals(row.sourceService())
                                && ReconRepository.SCOPE_COMPLETED.equals(row.scopeStatus()));

        return ReconScopeResult.builder()
                .tenantId(tenantId)
                .allCompleted(allCompleted)
                .sources(sources)
                .build();
    }

    private static @Nullable OffsetDateTime toKstOffset(@Nullable Instant instant) {
        return instant == null ? null : instant.atZone(KST).toOffsetDateTime();
    }
}
