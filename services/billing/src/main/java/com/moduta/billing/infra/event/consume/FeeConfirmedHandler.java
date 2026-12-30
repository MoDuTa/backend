package com.moduta.billing.infra.event.consume;

import static com.moduta.billing.infra.event.consume.PayloadReader.require;

import com.moduta.billing.application.charge.ApplyCharge;
import com.moduta.billing.application.charge.dto.ApplyChargeCommand;
import com.moduta.billing.infra.event.consume.dto.FeeConfirmedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-02 요금 확정·정정을 받아 F-BIL-17 대여 요금 확정과 미납 등록을 부른다. */
@Component
@RequiredArgsConstructor
public class FeeConfirmedHandler {

    private static final EventType<FeeConfirmedPayload> TYPE =
            new EventType<>("EV-RNT-02", 1, FeeConfirmedPayload.class);

    private final EventProcessor events;
    private final ApplyCharge applyCharge;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'fee-confirmed')}")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> PayloadReader.apply(
                        PayloadReader.readRental(event, tenantId -> toCommand(tenantId, payload)),
                        applyCharge::execute));
    }

    private static ApplyChargeCommand toCommand(String tenantId, FeeConfirmedPayload payload) {
        long revision = require(payload.getFeeRevision(), "feeRevision");
        int amount = require(payload.getAmount(), "amount");
        boolean isNoCharge = require(payload.getNoCharge(), "isNoCharge");
        if (revision < 1 || amount < 0 || (isNoCharge && amount > 0)) {
            throw new IllegalArgumentException("확정 차수나 요금이 계약과 다릅니다: 차수 " + revision);
        }
        return ApplyChargeCommand.builder()
                .tenantId(tenantId)
                .rentalId(require(payload.getRentalId(), "rentalId"))
                .rentRequestId(require(payload.getRentRequestId(), "rentRequestId"))
                .userId(payload.getUserId())
                .passId(require(payload.getPassId(), "passId"))
                .revision(revision)
                .amount(amount)
                .endReason(require(payload.getEndReason(), "endReason"))
                .startedAt(require(payload.getStartedAt(), "startedAt"))
                .isNoCharge(isNoCharge)
                .correctionCause(payload.getCorrectionCause())
                .build();
    }
}
