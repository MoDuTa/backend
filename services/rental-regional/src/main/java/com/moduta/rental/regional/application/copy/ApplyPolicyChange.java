package com.moduta.rental.regional.application.copy;

import com.moduta.rental.regional.domain.copy.PolicyChange;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-26 사본 갱신·대조(1·2단계, 정책). 변경 순서가 바로 다음일 때만 버전을 넣거나 뺀다. */
@Service
@RequiredArgsConstructor
public class ApplyPolicyChange {

    private final PolicyCopyRepository policies;

    /** 반영한 결과 */
    public enum Outcome {
        /** 반영했다 */
        APPLIED,
        /** 이미 반영한 순서다 */
        IGNORED,
        /** 앞의 변경이 빠졌다. {@link RestorePolicyCopy}로 원본의 전체를 받아야 한다 */
        MISSING_BEFORE
    }

    @Transactional
    public Outcome execute(PolicyChange change) {
        long lastChangeSeq = policies.lockLastChangeSeq();
        if (change.changeNo() <= lastChangeSeq) {
            return Outcome.IGNORED;
        }
        if (change.changeNo() > lastChangeSeq + 1) {
            return Outcome.MISSING_BEFORE;
        }
        @Nullable PolicyVersion version = change.version();
        if (version == null) {
            policies.delete(change.policyVersion());
        } else {
            policies.save(version);
        }
        policies.saveLastChangeSeq(change.changeNo());
        return Outcome.APPLIED;
    }
}
