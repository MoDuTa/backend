package com.moduta.tenant.application.tenant;

import com.moduta.tenant.domain.tenant.GatewayEvidence.Observation;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-TNT-12 정리 확인. 독립 관측 전달 경로에서 호출한다. EV-INF-04 수신기에서는 만들지 않는다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class VerifyTeardownObservation {
    private final TeardownChecks checks;
    private final TransactionTemplate transactions;
    private final ApproveTeardown approve;

    public Optional<String> execute(Observation observed) {
        var status = transactions.execute(s -> checks.recordObservation(observed, false));
        if (status != TeardownChecks.ObservationStatus.MATCHED) {
            log.info("F-TNT-12 OBSERVE result={}", status);
            return Optional.empty();
        }
        // 기존 작업의 재승인은 독립 관측을 다시 받았더라도 자동 실행하지 않는다.
        var attempt = approve.attempt(observed, null);
        log.info("F-TNT-12 OBSERVE result={}", attempt.result());
        return attempt.jobId();
    }
}
