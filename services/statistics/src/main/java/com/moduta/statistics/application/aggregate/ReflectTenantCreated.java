package com.moduta.statistics.application.aggregate;

import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantCreatedCommand;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import com.moduta.statistics.domain.copy.TenantCopyRepository.TenantSnapshotRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-STT-03 통계 사전 집계 반영 (2단계: EV-TNT-01 지자체 생성).
 *
 * <p>먼저 도착한 EV-TNT-02·03의 최신 상태·이름은 덮어쓰지 않고(E2), 등록 적용 이력(appliedNo=1)을
 * 기록해 이어지는 이력이 있으면 연속 확인 번호를 전진시킨다.
 */
@Service
@RequiredArgsConstructor
public class ReflectTenantCreated {

    private static final String HISTORY_SOURCE_EVENT = "EVENT";

    private final TenantCopyRepository tenantCopyRepository;
    private final TenantHistoryChainAdvancer chainAdvancer;

    @Transactional
    public void execute(ReflectTenantCreatedCommand command) {
        String tenantId = command.getTenantId();
        tenantCopyRepository.ensureSnapshotExists(tenantId);
        tenantCopyRepository.lockSnapshot(tenantId);

        tenantCopyRepository.updateNameIfNewer(tenantId, command.getTenantName(), command.getInfoChangeNo());
        tenantCopyRepository.initializeStatusIfEmpty(
                tenantId,
                command.getOperationStatus(),
                command.getAppliedNo(),
                command.getAppliedAt(),
                command.getLatestChangeNo(),
                null,
                null,
                null);

        if (command.getOperationStatus() == TenantStatus.REGISTERED) {
            tenantCopyRepository.insertStatusHistoryIfAbsent(
                    tenantId,
                    command.getAppliedNo(),
                    null,
                    TenantStatus.REGISTERED,
                    command.getAppliedAt(),
                    HISTORY_SOURCE_EVENT);
        }

        TenantSnapshotRow updated = tenantCopyRepository.lockSnapshot(tenantId);
        chainAdvancer.advance(updated, null);
    }
}
