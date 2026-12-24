package com.moduta.billing.application.copy;

import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.domain.copy.PolicySyncRepository;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-14 이용권 상품 사본 갱신(3단계, E2). 대조한 지 하루가 지났거나 다시 물을 때가 된 지자체가 있으면 전체를 policy와 비교해 놓친 변경을 채운다.
 *
 * <p>지자체마다 따로 저장하므로 도중에 멈추거나 두 pod가 함께 돌아도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcilePolicyCopies {

    private final PolicyPort policyPort;
    private final PolicySyncRepository syncs;
    private final RestorePolicyCopy restorePolicyCopy;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        OffsetDateTime startedAt = now();
        if (!syncs.isReconcileDue(startedAt)) {
            return;
        }
        Map<String, Long> lastChangeNos;
        try {
            lastChangeNos = policyPort.listLastChangeNos();
        } catch (RuntimeException e) {
            log.warn("정책의 변경 순서 목록을 받지 못해 지금 사본을 두고 다시 묻습니다", e);
            transaction.executeWithoutResult(
                    status -> syncs.postponeDue(startedAt, startedAt.plus(RestorePolicyCopy.RETRY_DELAY)));
            return;
        }
        Map<String, Long> copied = syncs.findLastChangeSeqsWithCurrentVersion(startedAt);
        Set<String> waiting = syncs.findWaitingTenantIds(startedAt);
        boolean isAllSaved = true;
        for (Map.Entry<String, Long> source : lastChangeNos.entrySet()) {
            if (!waiting.contains(source.getKey()) && copied.getOrDefault(source.getKey(), 0L) < source.getValue()) {
                isAllSaved &= restore(source.getKey());
            }
        }
        if (isAllSaved) {
            transaction.executeWithoutResult(status -> syncs.saveReconciled(startedAt, now()));
        }
    }

    /** @return 저장하다 실패하지 않았는지. 실패하면 대조를 마친 것으로 적지 않아 다음 회차에 다시 한다 */
    private boolean restore(String tenantId) {
        try {
            restorePolicyCopy.execute(tenantId);
            return true;
        } catch (RuntimeException e) {
            log.warn("정책 사본을 저장하지 못해 다음 회차에 다시 합니다: {}", tenantId, e);
            return false;
        }
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
