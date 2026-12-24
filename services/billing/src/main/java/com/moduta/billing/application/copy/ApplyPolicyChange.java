package com.moduta.billing.application.copy;

import com.moduta.billing.domain.copy.PolicyChange;
import com.moduta.billing.domain.copy.PolicyCopyRepository;
import com.moduta.billing.domain.copy.PolicySyncRepository;
import com.moduta.billing.domain.copy.PolicyVersion;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-14 이용권 상품 사본 갱신(1·2단계). 변경 순서가 바로 다음일 때만 버전을 넣거나 뺀다. */
@Service
@RequiredArgsConstructor
public class ApplyPolicyChange {

    private final PolicySyncRepository syncs;
    private final PolicyCopyRepository policies;
    private final DatabaseTime databaseTime;

    /** 반영한 결과. {@code DONE}이 아니면 {@link RestorePolicyCopy}로 원본의 전체를 받아야 한다. */
    public enum Outcome {
        /** 반영했거나 이미 반영한 순서다 */
        DONE,
        /** 앞의 변경이 빠져 반영하지 않았다 */
        MISSING_BEFORE,
        /** 순서는 맞지만 시행 중인 버전이 없다 */
        NO_CURRENT_VERSION
    }

    @Transactional
    public Outcome execute(PolicyChange change) {
        long lastChangeSeq = syncs.lock(change.tenantId());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        if (change.changeNo() > lastChangeSeq + 1) {
            return Outcome.MISSING_BEFORE;
        }
        if (change.changeNo() == lastChangeSeq + 1) {
            apply(change);
            syncs.saveApplied(change.tenantId(), change.changeNo(), now);
        }
        return policies.hasCurrentVersion(change.tenantId(), now) ? Outcome.DONE : Outcome.NO_CURRENT_VERSION;
    }

    private void apply(PolicyChange change) {
        @Nullable PolicyVersion version = change.version();
        if (version == null) {
            policies.delete(change.tenantId(), change.policyVersion());
        } else {
            policies.save(change.tenantId(), version);
        }
    }
}
