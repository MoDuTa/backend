package com.moduta.billing.application.charge;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.billing.application.pass.PassRideRecorder;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.ChargeEventPort;
import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.arrears.ArrearsStatus;
import com.moduta.billing.domain.charge.ChargeCorrectionRepository;
import com.moduta.billing.domain.charge.ChargeRejectReason;
import com.moduta.billing.domain.charge.ChargeRevision;
import com.moduta.billing.domain.charge.ChargeRevisionContent;
import com.moduta.billing.domain.charge.ChargeRevisionRepository;
import com.moduta.billing.domain.charge.ChargeRevisionResult;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.charge.RentalCharge;
import com.moduta.billing.domain.charge.RentalChargeRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.common.core.number.BusinessNumbers;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** 환불 합계가 낸 금액을 넘는 상태는 DB 제약(ck_arrears_refund)이 막아 만들 수 없으므로, 그 판정만 저장소를 가짜로 바꿔 본다. */
@ExtendWith(MockitoExtension.class)
class ChargeCorrectorTest {

    @Mock
    MemberRepository members;

    @Mock
    RentalChargeRepository charges;

    @Mock
    ChargeRevisionRepository revisions;

    @Mock
    ArrearsRepository arrears;

    @Mock
    ChargeCorrectionRepository corrections;

    @Mock
    DiffRefundRepository diffRefunds;

    @Mock
    PassRideRecorder rides;

    @Mock
    OpsCaseRepository opsCases;

    @Mock
    ChargeEventPort chargeEvents;

    @Mock
    AlertPort alerts;

    @Mock
    BusinessNumbers numbers;

    @InjectMocks
    ChargeCorrector corrector;

    @Test
    @DisplayName("F-BIL-12 E3 차액 환불의 합계가 처음 낸 금액을 넘으면 청구를 바꾸지 않고 최종 거절한다")
    void rejectsOverPaid() {
        RentalCharge charge = RentalCharge.create(
                ChargeRevision.applied(content(1, 30_000, "THEFT_CONVERTED"), START), "U1", false, START);
        Arrears paid = Arrears.create("A1", charge, START);
        ReflectionTestUtils.setField(paid, "status", ArrearsStatus.PAID);
        ReflectionTestUtils.setField(paid, "paidAmount", 30_000);
        ReflectionTestUtils.setField(paid, "refundRequestedTotal", 5_000);
        when(arrears.findByRentalId("001-R1")).thenReturn(Optional.of(paid));

        corrector.correct(charge, content(2, 2_000, "RETURNED"), START);

        ArgumentCaptor<ChargeRevision> saved = ArgumentCaptor.forClass(ChargeRevision.class);
        verify(revisions).insert(saved.capture(), eq(START));
        assertThat(saved.getValue().getResult()).isEqualTo(ChargeRevisionResult.REJECTED);
        assertThat(saved.getValue().getRejectReason()).isEqualTo(ChargeRejectReason.REFUND_OVER_PAID);
        verify(chargeEvents).publishProcessed(any());
        verify(opsCases).insertIfAbsent(any());
        verify(charges, never()).correctIfNewer(any());
        verifyNoInteractions(corrections, diffRefunds);
    }

    private static ChargeRevisionContent content(long revision, int amount, String endReason) {
        return new ChargeRevisionContent("001-R1", revision, "001", amount, endReason, null, false);
    }
}
