package com.moduta.billing.application.opscase;

import com.moduta.billing.application.port.AccountPort;
import com.moduta.billing.application.port.AccountPort.OperatorPage;
import com.moduta.billing.domain.opscase.BillingOperatorRepository;
import com.moduta.billing.domain.opscase.ListedOperator;
import com.moduta.billing.domain.opscase.OperatorState;
import com.moduta.billing.domain.opscase.OperatorStatus;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-21 미결 결제·환불 상태 확인(하루 한 번 대조). 모든 청구 담당 계정의 상태를 account와 맞춰 놓친 EV-ACC-08을 채운다(D-BIL-46).
 *
 * <p>사본은 account를 부르기 전에 읽어 둔 것과 비교해 바꾼다. 대조하는 사이에 통지나 다른 대조가 바꾼 계정을 옛 목록으로 되돌리지 않는다. account는 트랜잭션 밖에서 부르고
 * 계정마다 따로 반영한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileOperatorCopies {

    private final AccountPort accountPort;
    private final BillingOperatorRepository operators;
    private final OperatorCaseReleaser releaser;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    public void execute() {
        Map<String, OperatorState> before = operators.findAllStates().stream()
                .collect(Collectors.toMap(OperatorState::accountId, Function.identity()));
        Set<String> listed = new HashSet<>();
        @Nullable String cursor = null;
        do {
            OperatorPage page;
            try {
                page = accountPort.listBillingOperators(cursor);
            } catch (RuntimeException e) {
                log.warn("청구 담당 계정 목록을 끝까지 받지 못해 받은 계정만 맞추고 나머지는 다음 대조에서 다시 합니다", e);
                return;
            }
            for (ListedOperator operator : page.operators()) {
                listed.add(operator.accountId());
                @Nullable OperatorState source = operator.state();
                if (source != null) {
                    apply(source.accountId(), now -> save(source, before.get(source.accountId()), now));
                }
            }
            if (page.nextCursor() != null && page.nextCursor().equals(cursor)) {
                log.error("청구 담당 계정 목록이 같은 쪽을 되풀이해 멈춥니다. 나머지는 다음 대조에서 다시 합니다");
                return;
            }
            cursor = page.nextCursor();
        } while (cursor != null);
        for (OperatorState missing : before.values()) {
            if (!listed.contains(missing.accountId()) && missing.status() == OperatorStatus.ACTIVE) {
                apply(missing.accountId(), now -> operators.stopIfUnchanged(missing, now));
            }
        }
    }

    /** 더 큰 버전이면 저장하고, 같은 버전이면 읽어 둔 상태 그대로일 때만 원본에 맞춘다. */
    private int save(OperatorState source, @Nullable OperatorState before, OffsetDateTime now) {
        if (operators.saveIfNewer(source, now) == 1) {
            return 1;
        }
        return before != null && before.stateVersion() == source.stateVersion()
                ? operators.correctIfUnchanged(source, before.status(), now)
                : 0;
    }

    /** 한 계정의 사본을 바꾸고 이전 배정을 푼다. 하나가 실패해도 나머지를 계속한다. */
    private void apply(String accountId, ToIntFunction<OffsetDateTime> change) {
        try {
            transaction.executeWithoutResult(status -> {
                OffsetDateTime now =
                        databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
                if (change.applyAsInt(now) == 1) {
                    releaser.releaseOutdated(accountId);
                }
            });
        } catch (RuntimeException e) {
            log.warn("청구 담당 계정의 사본을 맞추지 못해 지금 사본을 두고 다음 대조에서 다시 합니다: {}", accountId, e);
        }
    }
}
