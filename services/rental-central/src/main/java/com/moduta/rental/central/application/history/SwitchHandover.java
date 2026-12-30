package com.moduta.rental.central.application.history;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand.Action;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverRound;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.handover.HandoverVerificationRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-34 중앙 이용 내역 반영(철거 전 5단계, 조회 전환 기록). 통과한 검증으로만 상세 조회처를 중앙으로 바꾸고, 되돌릴 때는 그 검증을 무효로 한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class SwitchHandover {

    private final HandoverVerificationRepository verifications;
    private final DatabaseTime databaseTime;

    /** 그 차수의 지금 상태를 돌려준다. 이미 전환했거나 무효로 한 차수로 다시 와도 처음 시각이 남는다. */
    @Transactional
    public HandoverVerification execute(SwitchHandoverCommand command) {
        HandoverRound round = command.getRound();
        // 확정하고 있는 새 차수가 있으면 기다린다. 다음 문장에서 그 차수가 보인다
        verifications.lockTenant(round.prevTenantId());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        int changed = command.getAction() == Action.SWITCH
                ? switchTo(round, now)
                : verifications.invalidateIfPassed(round, now);
        if (changed > 0) {
            log.info(
                    "인수 검증의 조회 전환을 바꿨습니다: {}, prevTenantId={}, verifyRound={}, operatorId={}",
                    command.getAction(),
                    round.prevTenantId(),
                    round.verifyRound(),
                    command.getOperatorId());
        }
        return verifications
                .find(round)
                .filter(verification -> isDone(command.getAction(), verification))
                .orElseThrow(() -> new BusinessException(
                        command.getAction() == Action.SWITCH && verifications.isSwitched(round.prevTenantId())
                                ? RentalErrorCode.RNT_HANDOVER_SWITCHED
                                : RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED));
    }

    private int switchTo(HandoverRound round, OffsetDateTime now) {
        try {
            return verifications.switchIfLatestPassed(round, now);
        } catch (DuplicateKeyException e) {
            // 다른 차수로 전환돼 있다. 지자체마다 유효한 전환은 하나다(uq_verify_switched)
            throw new BusinessException(RentalErrorCode.RNT_HANDOVER_SWITCHED);
        }
    }

    private static boolean isDone(Action action, HandoverVerification verification) {
        return (action == Action.SWITCH ? verification.switchedAt() : verification.invalidatedAt()) != null;
    }
}
