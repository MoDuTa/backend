package com.moduta.rental.central.application.slot;

import com.moduta.rental.central.application.slot.dto.RequestResendCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 8 다른 지역 건 복구). 접수만 하고, 확인과 재전송 요청은 {@link RequestResend}가 따로 한다. */
@Service
@RequiredArgsConstructor
public class AcceptRecovery {

    private final ApplicationEventPublisher events;

    public void execute(RequestResendCommand command) {
        events.publishEvent(command);
    }
}
