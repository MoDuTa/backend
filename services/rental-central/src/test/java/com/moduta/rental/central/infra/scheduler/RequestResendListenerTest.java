package com.moduta.rental.central.infra.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.rental.central.application.slot.RequestResend;
import com.moduta.rental.central.application.slot.dto.RequestResendCommand;
import com.moduta.rental.central.domain.slot.BlockReason;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RequestResendListenerTest {

    private static final RequestResendCommand COMMAND = RequestResendCommand.builder()
            .userId("0193d4e7-1da0-7fa4-a501-f4c7b1632040")
            .blockReason(BlockReason.SLOT)
            .originTenantId("001")
            .rentRequestId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632001")
            .build();

    private final RequestResend requestResend = mock();
    private final List<Runnable> submitted = new ArrayList<>();
    private final RequestResendListener listener = new RequestResendListener(requestResend, submitted::add);

    @Test
    @DisplayName("API-RNT-50 접수한 스레드에서는 원래 지역을 부르지 않고 별도 작업으로 넘긴다")
    void runsSeparately() {
        listener.onAccepted(COMMAND);

        verifyNoInteractions(requestResend);
        assertThat(submitted).hasSize(1);
        submitted.getFirst().run();
        verify(requestResend).execute(COMMAND);
    }

    @Test
    @DisplayName("F-RNT-33 E7 원래 지역이 답하지 않으면 기록만 남기고 끝낸다")
    void leavesFailureToNextAttempt() {
        doThrow(RemoteCallException.noResponse("rental-regional", new IOException()))
                .when(requestResend)
                .execute(COMMAND);

        listener.onAccepted(COMMAND);

        assertThatCode(() -> submitted.getFirst().run()).doesNotThrowAnyException();
    }
}
