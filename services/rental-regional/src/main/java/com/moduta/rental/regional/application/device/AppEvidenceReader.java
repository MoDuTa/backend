package com.moduta.rental.regional.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.device.ReceivedVia;
import com.moduta.rental.regional.domain.device.SignedValue;
import com.moduta.rental.regional.domain.permit.SealedRecordOpener;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 앱이 전달한 증거의 서명을 확인하고 푼다(S2 2단계, E2).
 *
 * <p>증거에는 단말 키가 적혀 있지 않아 그 자전거의 현재 키와 만료 전 이전 키로 차례로 확인한다. 버리는 증거의 이상 건이 되돌려지지 않게 트랜잭션 밖에서 부른다.
 */
@Component
@RequiredArgsConstructor
class AppEvidenceReader {

    private final BikeCopyRepository bikes;
    private final DeviceMessageReader reader;
    private final SealedRecordOpener sealedRecords;
    private final DeviceAnomalies anomalies;

    /** 다른 요청에 실려 온 증거의 Base64를 푼다. Base64가 아니면 비어 있다. */
    static Optional<SignedValue> decode(SignedText text) {
        try {
            return Optional.of(SignedValue.of(text.signedPayload(), text.signature()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** 그 자전거의 단말 가운데 서명한 단말 */
    Optional<DeviceKey> findSigner(String bikeNo, SignedValue value, OffsetDateTime receivedAt) {
        return bikes.findPublicKeys(bikeNo, receivedAt).stream()
                .map(DeviceKey::of)
                .filter(key -> key.hasSigned(value))
                .findFirst();
    }

    /** 증거를 푼다. 버려야 하면 이상 건을 남기고 비어 있다. */
    Optional<ReadEvidence> read(String bikeNo, AppEvidence evidence, OffsetDateTime receivedAt) {
        Optional<DeviceKey> signer = findSigner(bikeNo, evidence.value(), receivedAt);
        if (signer.isEmpty()) {
            anomalies.leaveBadEvidence(bikeNo, SignatureFault.EVIDENCE_SIGNATURE, receivedAt);
            return Optional.empty();
        }
        if (evidence.kind() == EvidenceKind.SEALED_RECORDS) {
            return readSealed(bikeNo, evidence, signer.get(), receivedAt);
        }
        try {
            return Optional.of(read(evidence, signer.get()));
        } catch (BusinessException e) {
            // 400으로 답하면 앱이 같은 묶음을 계속 다시 보내 함께 담긴 다른 증거까지 막힌다
            anomalies.leaveBadEvidence(bikeNo, SignatureFault.UNREADABLE_EVIDENCE, receivedAt);
            return Optional.empty();
        }
    }

    /**
     * 승인에 실린 단말 응답을 푼다. 계약과 다르면 비어 있다.
     *
     * @param signer 응답에 서명한 단말
     */
    Optional<ReadEvidence> readResponse(String clientRef, SignedValue value, DeviceKey signer) {
        try {
            return Optional.of(read(new AppEvidence(clientRef, EvidenceKind.DEVICE_RESPONSE, value), signer));
        } catch (BusinessException e) {
            return Optional.empty();
        }
    }

    private ReadEvidence read(AppEvidence evidence, DeviceKey signer) {
        String ref = evidence.clientRef();
        return switch (evidence.kind()) {
            case EVENT ->
                new ReadEvidence(
                        ref,
                        signer,
                        List.of(ReceivedEvent.of(reader.readEvent(evidence.value()), ReceivedVia.APP)),
                        null,
                        null);
            case DEVICE_RESPONSE -> {
                DeviceResponse response = reader.readResponse(evidence.value());
                List<ReceivedEvent> events = response.events().stream()
                        .map(event -> ReceivedEvent.of(event, ReceivedVia.APP))
                        .toList();
                yield new ReadEvidence(ref, signer, events, response, null);
            }
            case NOT_EXECUTED_PROOF ->
                new ReadEvidence(ref, signer, List.of(), null, reader.readProof(evidence.value()));
            case SEALED_RECORDS -> throw new IllegalArgumentException("봉인된 사건 기록은 먼저 열어야 합니다");
        };
    }

    /** 묶음 안의 사건 하나가 잘못돼도 나머지는 처리한다. */
    private Optional<ReadEvidence> readSealed(
            String bikeNo, AppEvidence evidence, DeviceKey signer, OffsetDateTime receivedAt) {
        byte[] opened = sealedRecords.open(bikeNo, evidence.value().payload());
        if (opened == null) {
            anomalies.leaveBadEvidence(bikeNo, SignatureFault.SEAL_NOT_OPENED, receivedAt);
            return Optional.empty();
        }
        List<ReceivedEvent> events = new ArrayList<>();
        try {
            for (SignedValue value : reader.readSealedEvents(opened)) {
                readSealedEvent(bikeNo, value, signer, receivedAt)
                        .ifPresent(event -> events.add(ReceivedEvent.of(event, ReceivedVia.APP_SEALED)));
            }
        } catch (BusinessException e) {
            anomalies.leaveBadEvidence(bikeNo, SignatureFault.UNREADABLE_EVIDENCE, receivedAt);
            return Optional.empty();
        }
        return events.isEmpty()
                ? Optional.empty()
                : Optional.of(new ReadEvidence(evidence.clientRef(), signer, events, null, null));
    }

    private Optional<DeviceEvent> readSealedEvent(
            String bikeNo, SignedValue value, DeviceKey signer, OffsetDateTime receivedAt) {
        if (!signer.hasSigned(value)) {
            anomalies.leaveBadEvidence(bikeNo, SignatureFault.EVENT_SIGNATURE, receivedAt);
            return Optional.empty();
        }
        try {
            return Optional.of(reader.readEvent(value));
        } catch (BusinessException e) {
            anomalies.leaveBadEvidence(bikeNo, SignatureFault.UNREADABLE_EVIDENCE, receivedAt);
            return Optional.empty();
        }
    }
}
