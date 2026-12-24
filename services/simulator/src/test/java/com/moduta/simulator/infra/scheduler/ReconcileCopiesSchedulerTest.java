package com.moduta.simulator.infra.scheduler;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.simulator.application.device.DeleteExpiredRecords;
import com.moduta.simulator.application.device.ReconcileCopies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReconcileCopiesSchedulerTest {

    private final ReconcileCopies reconcileCopies = mock();
    private final DeleteExpiredRecords deleteExpiredRecords = mock();
    private final ReconcileCopiesScheduler scheduler =
            new ReconcileCopiesScheduler(reconcileCopies, deleteExpiredRecords);

    @Test
    @DisplayName("ERD 6장 사본을 대조한 때에만 보존 기간이 지난 기록을 함께 지운다")
    void deletesOnlyAfterReconcile() {
        when(reconcileCopies.execute()).thenReturn(0);
        scheduler.run();
        verifyNoInteractions(deleteExpiredRecords);

        when(reconcileCopies.execute()).thenReturn(1);
        scheduler.run();
        verify(deleteExpiredRecords).execute();
    }
}
