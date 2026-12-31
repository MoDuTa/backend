package com.moduta.rental.regional.application.handover;

import com.moduta.rental.regional.application.handover.dto.HandoverSwitch;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand;
import com.moduta.rental.regional.application.port.HandoverPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-RNT-34 중앙 이용 내역 반영(중앙) 철거 전 5단계. 통과한 차수로 조회를 전환하거나 검증을 무효로 한다. 판정은 중앙이 한다. */
@Service
@RequiredArgsConstructor
public class SwitchHandover {

    private final HandoverSourceReader reader;
    private final HandoverPort central;

    public HandoverSwitch execute(SwitchHandoverCommand command) {
        return central.switchHandover(reader.requireEndAppliedNo(), command);
    }
}
