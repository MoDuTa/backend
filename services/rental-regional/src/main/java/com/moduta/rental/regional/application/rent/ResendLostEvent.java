package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.rent.dto.ResendLostEventCommand;
import com.moduta.rental.regional.application.rent.dto.ResendStatus;
import com.moduta.rental.regional.domain.RentalErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 8의 원래 지역 쪽). 다른 지역에서 막힌 이용자의 대여가 이 지역 것이면 유실됐을 수 있는 이벤트를 다시
 * 보낸다.
 */
@Service
@RequiredArgsConstructor
public class ResendLostEvent {

    private final LostEventResender resender;
    private final DeploymentNames names;

    @Transactional
    public ResendStatus execute(ResendLostEventCommand command) {
        if (!command.getRentRequestId()
                .startsWith(names.tenantId().orElseThrow().value() + "-")) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        return resender.resend(command.getUserId(), command.getReason(), command.getRentRequestId())
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND));
    }
}
