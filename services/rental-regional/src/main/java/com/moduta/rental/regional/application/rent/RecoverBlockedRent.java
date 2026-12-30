package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.rent.dto.RecoverBlockedRentCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-01 자전거 대여(E1). 막힌 이용자가 다시 시도할 때, 유실됐을 수 있는 자리 해제와 요금 확정을 다시 보낸다(D-RNT-132·134).
 *
 * <p>거절 응답을 보낸 뒤에 따로 부른다. 이번 거절은 바꾸지 않고 다음 시도에서 다시 판정한다.
 */
@Service
@RequiredArgsConstructor
public class RecoverBlockedRent {

    private final CentralSlotPort slots;
    private final LostEventResender resender;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;

    /** 다른 지역의 건이면 중앙 rental에 맡긴다. 지역끼리는 직접 부르지 않는다. */
    public void execute(RecoverBlockedRentCommand command) {
        if (!command.blocker().tenantId().equals(names.tenantId().orElseThrow().value())) {
            slots.requestRecovery(command.userId(), command.reason(), command.blocker());
            return;
        }
        transaction.executeWithoutResult(status -> resender.resend(
                command.userId(), command.reason(), command.blocker().number()));
    }
}
