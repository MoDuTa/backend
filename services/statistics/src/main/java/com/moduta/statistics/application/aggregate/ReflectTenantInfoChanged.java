package com.moduta.statistics.application.aggregate;

import com.moduta.statistics.application.aggregate.dto.ReflectTenantInfoChangedCommand;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-STT-03 통계 사전 집계 반영 (4단계: EV-TNT-03 지자체 기본 정보 변경).
 *
 * <p>info_change_no가 보유한 값보다 클 때만 지자체 이름을 갱신하며, 생성 이벤트보다 먼저 와도 사본을 생성한다(E2).
 */
@Service
@RequiredArgsConstructor
public class ReflectTenantInfoChanged {

    private final TenantCopyRepository tenantCopyRepository;

    @Transactional
    public void execute(ReflectTenantInfoChangedCommand command) {
        String tenantId = command.getTenantId();
        tenantCopyRepository.ensureSnapshotExists(tenantId);
        tenantCopyRepository.updateNameIfNewer(tenantId, command.getTenantName(), command.getInfoChangeNo());
    }
}
