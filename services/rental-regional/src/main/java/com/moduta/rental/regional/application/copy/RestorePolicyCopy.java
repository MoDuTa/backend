package com.moduta.rental.regional.application.copy;

import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.domain.copy.PolicyCopyRepository;
import com.moduta.rental.regional.domain.copy.PolicySnapshot;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-26 사본 갱신·대조(1·3·5단계, 정책). 원본이 준 시행 중·시행 예정 버전으로 정책 사본을 통째로 바꾼다.
 *
 * <p>원본은 트랜잭션 밖에서 부른다. 응답하지 않으면 예외를 그대로 던지고 사본은 바꾸지 않는다.
 */
@Service
@RequiredArgsConstructor
public class RestorePolicyCopy {

    private final PolicyPort policyPort;
    private final PolicyCopyRepository policies;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /**
     * 원본의 전체를 받아 바꾼다. 묻는 사이에 더 최신 변경을 반영했으면 받은 값을 버린다.
     *
     * @return 바꿨는지
     */
    public boolean execute() {
        PolicySnapshot snapshot = policyPort.getSnapshot();
        return Boolean.TRUE.equals(transaction.execute(status -> replace(snapshot)));
    }

    private boolean replace(PolicySnapshot snapshot) {
        if (policies.lockLastChangeSeq() > snapshot.lastChangeNo()) {
            return false;
        }
        snapshot.versions().forEach(policies::save);
        policies.deleteUnlisted(snapshot);
        policies.saveLastChangeSeq(snapshot.lastChangeNo());
        policies.markChecked(OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS));
        return true;
    }
}
