package com.moduta.billing.application.opscase;

import com.moduta.billing.domain.opscase.BillingOperatorRepository;
import com.moduta.billing.domain.opscase.OperatorState;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-21 미결 결제·환불 상태 확인(담당자 상태 확인). account가 알린 계정의 발급·중지·재개를 사본에 반영하고, 이전 배정을 푼다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyOperatorState {

    private final BillingOperatorRepository operators;
    private final OperatorCaseReleaser releaser;
    private final DatabaseTime databaseTime;

    /** 늦게 온 버전은 버린다. 중지를 놓치고 재개만 받아도 버전이 올랐으므로 이전 배정을 푼다. */
    @Transactional
    public void execute(OperatorState state) {
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        if (operators.saveIfNewer(state, now) == 1) {
            releaser.releaseOutdated(state.accountId());
        } else if (operators.blockIfConflicting(state) == 1) {
            log.error(
                    "같은 버전에 다른 상태가 와서 담당 계정을 막았습니다. 다음 대조에서 확인합니다. {}, 버전 {}", state.accountId(), state.stateVersion());
        }
    }
}
