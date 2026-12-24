package com.moduta.billing.application.copy;

import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.domain.copy.PolicyCopyRepository;
import com.moduta.billing.domain.copy.PolicySnapshot;
import com.moduta.billing.domain.copy.PolicySyncRepository;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-14 이용권 상품 사본 갱신(4단계, E2). policy가 준 시행 중·시행 예정 버전으로 한 지자체의 사본을 통째로 바꾼다.
 *
 * <p>policy는 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RestorePolicyCopy {

    /** policy가 답하지 않으면 다시 물을 때까지의 시간(안) */
    static final Duration RETRY_DELAY = Duration.ofHours(1);

    private final PolicyPort policyPort;
    private final PolicySyncRepository syncs;
    private final PolicyCopyRepository policies;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /**
     * 원본의 전체를 받아 바꾼다. 정책 이력이 없는 지자체면 바꾸지 않는다.
     *
     * <p>앞의 실패로 다시 물을 때를 기다리는 지자체면 묻지 않고 그 시각도 그대로 둔다. 그 시각의 대조가 빠진 변경을 모두 채운다.
     *
     * <p>이벤트와 대조가 함께 물을 수 있다. 묻는 사이에 다른 쪽이 실패해 적은 시각은, 그 시각을 믿고 끝낸 이벤트가 있을 수 있어 이쪽의 결과로 지우거나 미루지 않는다.
     *
     * @return policy가 답했는지. 거짓이면 사본을 그대로 두고, 적어 둔 시각에 다시 대조한다
     */
    public boolean execute(String tenantId) {
        OffsetDateTime startedAt = now();
        if (syncs.isWaitingRetry(tenantId, startedAt)) {
            return false;
        }
        Optional<PolicySnapshot> snapshot;
        try {
            snapshot = policyPort.findSnapshot(tenantId);
        } catch (RuntimeException e) {
            log.warn("정책 전체를 받지 못해 지금 사본을 두고 다시 묻습니다: {}", tenantId, e);
            transaction.executeWithoutResult(status -> retryLater(tenantId, startedAt));
            return false;
        }
        snapshot.ifPresent(found -> transaction.executeWithoutResult(status -> replace(tenantId, found, startedAt)));
        return true;
    }

    private void replace(String tenantId, PolicySnapshot snapshot, OffsetDateTime startedAt) {
        if (syncs.lock(tenantId) > snapshot.lastChangeNo()) {
            // 묻는 사이에 더 최신 변경을 반영했다
            return;
        }
        snapshot.versions().forEach(version -> policies.save(tenantId, version));
        policies.deleteUnlisted(tenantId, snapshot.versions());
        syncs.saveRestored(tenantId, snapshot.lastChangeNo(), startedAt);
    }

    private void retryLater(String tenantId, OffsetDateTime startedAt) {
        syncs.lock(tenantId);
        syncs.saveRetryAt(tenantId, now().plus(RETRY_DELAY), startedAt);
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
