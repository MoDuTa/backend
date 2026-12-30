package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.device.SignedValue;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 대여 승인(API-RNT-03)과 임시잠금 해제 승인(API-RNT-08)에 실려 온 증거를 승인보다 먼저 반영한다(D-RNT-173).
 *
 * <p>승인을 거절하더라도 반영한 증거는 되돌리지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ApprovalEvidences {

    private static final String RESPONSE = "response";
    private static final String SEALED = "sealed";

    private final AppEvidenceReader reader;
    private final AppEvidenceJudge judge;

    /**
     * 승인에 실린 값.
     *
     * @param purpose 무엇을 푸는 승인인지
     * @param requestId 대여 요청 번호나 임시잠금 해제 요청 번호
     * @param sealedRecords 봉인된 사건 기록. 없으면 null
     * @param isBeforeDeadline 시도 마감 전에 받았는지
     */
    public record Carried(
            DeviceResponse.Purpose purpose,
            String requestId,
            String bikeNo,
            SignedText deviceResponse,
            @Nullable SignedText sealedRecords,
            OffsetDateTime receivedAt,
            boolean isBeforeDeadline) {}

    /** 서명을 확인한 단말 응답과 서명한 단말 */
    public record SignedResponse(DeviceKey key, DeviceResponse response) {}

    /** 증거를 반영하고, 승인에 쓸 단말 응답을 돌려준다. 서명이 틀리거나 계약과 다른 응답이면 비어 있다. */
    public Optional<SignedResponse> receive(Carried carried) {
        Optional<ReadEvidence> response = decode(carried.deviceResponse())
                .flatMap(value -> reader.findSigner(carried.bikeNo(), value, carried.receivedAt())
                        .flatMap(signer -> reader.readResponse(RESPONSE, value, signer)));
        Map<DeviceKey, List<ReadEvidence>> byDevice = new LinkedHashMap<>();
        response.ifPresent(read ->
                byDevice.computeIfAbsent(read.key(), key -> new ArrayList<>()).add(read));
        if (carried.sealedRecords() != null) {
            decode(carried.sealedRecords())
                    .map(value -> new AppEvidence(SEALED, EvidenceKind.SEALED_RECORDS, value))
                    .flatMap(evidence -> reader.read(carried.bikeNo(), evidence, carried.receivedAt()))
                    .ifPresent(read -> byDevice.computeIfAbsent(read.key(), key -> new ArrayList<>())
                            .add(read));
        }
        AppEvidenceJudge.Approval approval =
                new AppEvidenceJudge.Approval(carried.purpose(), carried.requestId(), carried.isBeforeDeadline());
        byDevice.forEach((key, evidences) ->
                judge.judge(new DeviceSource(carried.bikeNo(), key, carried.receivedAt()), evidences, approval));
        return response.flatMap(
                read -> Optional.ofNullable(read.response()).map(answered -> new SignedResponse(read.key(), answered)));
    }

    private static Optional<SignedValue> decode(SignedText text) {
        try {
            return Optional.of(SignedValue.of(text.signedPayload(), text.signature()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
