package com.moduta.rental.central.application.slot;

import com.moduta.rental.central.application.port.RegionalRentalPort;
import com.moduta.rental.central.application.port.RegionalRentalPort.ResendResult;
import com.moduta.rental.central.application.slot.dto.RequestResendCommand;
import com.moduta.rental.central.domain.fee.RentalFeeStateRepository;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 8 다른 지역 건 복구). 지금 막고 있는 건이면 원래 지역 rental에 이벤트를 다시 보내 달라고 요청한다.
 *
 * <p>자리와 요금은 다시 온 이벤트로만 풀고 여기서는 바꾸지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RequestResend {

    private final UserSlotRepository slots;
    private final RentalFeeStateRepository fees;
    private final RegionalRentalPort regionalRental;

    public void execute(RequestResendCommand command) {
        if (!isBlocking(command)) {
            return;
        }
        ResendResult result = regionalRental.requestResend(
                command.getOriginTenantId(), command.getUserId(), command.getBlockReason(), command.getRentRequestId());
        log.info("막고 있는 대여의 재전송을 요청했습니다: {} {} {}", command.getRentRequestId(), command.getBlockReason(), result);
    }

    private boolean isBlocking(RequestResendCommand command) {
        return switch (command.getBlockReason()) {
            case SLOT ->
                slots.findOccupant(command.getUserId())
                        .filter(occupant -> occupant.rentRequestId().equals(command.getRentRequestId()))
                        .isPresent();
            case FEE_PENDING -> fees.isBlocking(command.getUserId(), command.getRentRequestId());
        };
    }
}
