package com.moduta.simulator.infra.scheduler;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import com.moduta.simulator.application.device.LockArrivedBikes;
import com.moduta.simulator.application.device.SendDueStatusReports;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class StatusReportSchedulerTest {

    private final LockArrivedBikes lockArrivedBikes = mock();
    private final SendDueStatusReports sendDueStatusReports = mock();

    @Test
    @DisplayName("F-SIM-10 도착한 자전거를 먼저 잠그고 상태를 보고한다")
    void locksBeforeReporting() {
        new StatusReportScheduler(lockArrivedBikes, sendDueStatusReports).run();

        InOrder order = inOrder(lockArrivedBikes, sendDueStatusReports);
        order.verify(lockArrivedBikes).execute();
        order.verify(sendDueStatusReports).execute();
    }
}
