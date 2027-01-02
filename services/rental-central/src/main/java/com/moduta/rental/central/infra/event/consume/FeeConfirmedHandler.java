package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.central.application.fee.RegisterFirstFee;
import com.moduta.rental.central.application.history.RecordRideFee;
import com.moduta.rental.central.domain.fee.FirstFee;
import com.moduta.rental.central.domain.history.RideFee;
import com.moduta.rental.central.infra.event.consume.dto.FeeConfirmedPayload;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-02 요금 확정·정정을 받아 F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 5)과 F-RNT-34 중앙 이용 내역 반영(2단계)을 부른다. */
@Component
@RequiredArgsConstructor
public class FeeConfirmedHandler {

    private static final EventType<FeeConfirmedPayload> TYPE =
            new EventType<>("EV-RNT-02", 1, FeeConfirmedPayload.class);

    private final EventProcessor events;
    private final RegisterFirstFee registerFirstFee;
    private final RecordRideFee recordRideFee;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'fee-confirmed')}")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> {
            RideFee fee = toFee(new PayloadFields(event), payload);
            @Nullable String userId = payload.getUserId();
            // 정정과 탈퇴 확정으로 회원 번호를 지운 대여는 새 대여를 막지 않는다(D-RNT-113·184)
            if (fee.getFeeRevision() == FirstFee.REVISION && userId != null) {
                // 회원의 자리를 먼저 잠가 탈퇴 확정과 같은 순서로 행을 잡는다
                registerFirstFee.execute(new FirstFee(fee.getRideId(), fee.getTenantId(), userId, fee.getAmount()));
            }
            recordRideFee.execute(fee);
        });
    }

    private static RideFee toFee(PayloadFields fields, FeeConfirmedPayload payload) {
        String rentalId = fields.require(payload.getRentalId(), "rentalId");
        return RideFee.builder()
                .rideId(rentalId)
                .tenantId(fields.requireTenantOf(rentalId))
                .feeRevision(fields.requireAtLeast(payload.getFeeRevision(), 1, "feeRevision"))
                .amount(fields.requireAtLeast(payload.getAmount(), 0, "amount"))
                .endedAt(fields.require(payload.getEndedAt(), "endedAt"))
                .returnStationId(payload.getReturnStationId())
                .endReason(fields.require(payload.getEndReason(), "endReason"))
                .build();
    }
}
