package com.moduta.rental.central.infra.scheduler;

import com.moduta.rental.central.application.slot.RequestResend;
import com.moduta.rental.central.application.slot.dto.RequestResendCommand;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 8). 접수 응답을 늦추지 않게 다른 스레드에서 원래 지역에 요청한다. */
@Slf4j
@Component
public class RequestResendListener {

    private final RequestResend requestResend;
    private final TaskExecutor executor;

    public RequestResendListener(
            RequestResend requestResend, @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.requestResend = requestResend;
        this.executor = executor;
    }

    @EventListener
    public void onAccepted(RequestResendCommand command) {
        executor.execute(() -> {
            try {
                requestResend.execute(command);
            } catch (RuntimeException e) {
                // 막기는 그대로고, 이용자가 다시 시도하면 또 요청하므로 기록만 남긴다(E7)
                log.warn("막고 있는 대여의 재전송을 요청하지 못했습니다: {}", command.getRentRequestId(), e);
            }
        });
    }
}
