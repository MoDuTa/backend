package com.moduta.billing.application.opscase;

import com.moduta.billing.domain.opscase.ManualCheckCaseRepository;
import com.moduta.billing.domain.opscase.ReleasedCase;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 중지됐거나 버전이 오른 담당 계정의 열린 배정을 풀어 배정 대기로 돌린다(D-BIL-46). 계정의 상태를 바꾼 트랜잭션에서 부른다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OperatorCaseReleaser {

    private final ManualCheckCaseRepository cases;
    private final OperatorAlertRequester alerts;
    private final DatabaseTime databaseTime;

    /** 푼 시각은 담당 계정을 잡은 뒤에 읽는다. 기다리는 동안 끝난 배정보다 이르게 남지 않는다. */
    public void releaseOutdated(String accountId) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        for (ReleasedCase released : cases.releaseOutdated(accountId, now)) {
            log.warn("담당 계정의 상태가 바뀌어 배정을 풀었습니다. 다시 배정해야 합니다. 건 {}, 담당 계정 {}", released.caseId(), accountId);
            alerts.requestReleased(released, accountId, now);
        }
    }
}
