package com.moduta.rental.regional.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceResult;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceResult.Received;
import com.moduta.rental.regional.application.device.dto.EvidenceResult;
import com.moduta.rental.regional.application.rent.RentRequestReader;
import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.SignedValue;
import com.moduta.rental.regional.domain.lock.LockJudgementRepository.LockAnswer;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * S2 단말 증거 전달(F-RNT-01 9단계·E11·E12, F-RNT-03 A2, F-RNT-04 4단계·A1-5). 앱이 단말에서 받아 둔 증거를 단말 서명으로 확인해 판정한다.
 *
 * <p>로그인한 사람이면 누구나 전달한다. 대여 요청과 대여의 결과는 그 이용자가 전달했을 때만 준다.
 */
@Service
@RequiredArgsConstructor
public class DeliverDeviceEvidence {

    private final BikeLocks locks;
    private final BikeCopyRepository bikes;
    private final AppEvidenceReader reader;
    private final AppEvidenceJudge judge;
    private final RentRequestReader rentRequests;
    private final DeliveredRentals rentals;
    private final DatabaseTime databaseTime;

    /** 증거 하나가 잘못돼도 나머지는 처리하고, 증거마다 접수 결과를 돌려준다. */
    public DeliverDeviceEvidenceResult execute(DeliverDeviceEvidenceCommand command) {
        OffsetDateTime receivedAt = databaseTime.now().atOffset(ZoneOffset.UTC);
        String bikeNo = command.getBikeNo();
        if (!locks.isLocal(bikeNo)) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_MISMATCH);
        }
        List<AppEvidence> evidences = decode(command);
        if (!bikes.exists(bikeNo)) {
            throw new BusinessException(RentalErrorCode.RNT_BIKE_NOT_FOUND);
        }
        Map<DeviceKey, List<ReadEvidence>> byDevice = new LinkedHashMap<>();
        for (AppEvidence evidence : evidences) {
            reader.read(bikeNo, evidence, receivedAt)
                    .ifPresent(read -> byDevice.computeIfAbsent(read.key(), key -> new ArrayList<>())
                            .add(read));
        }
        Map<String, EvidenceResult> judged = new HashMap<>();
        byDevice.forEach(
                (key, group) -> judged.putAll(judge.judge(new DeviceSource(bikeNo, key, receivedAt), group, null)));
        String userId = command.getUserId();
        List<ReadEvidence> read =
                byDevice.values().stream().flatMap(List::stream).toList();
        Optional<LockAnswer> lastLock = rentals.findLastLock(userId, read);
        return new DeliverDeviceEvidenceResult(
                evidences.stream()
                        .map(evidence -> new Received(
                                evidence.clientRef(),
                                judged.getOrDefault(evidence.clientRef(), EvidenceResult.DISCARDED)))
                        .toList(),
                findOwnRequest(userId, read),
                rentals.findRental(userId, read).orElse(null),
                lastLock.map(LockAnswer::denyReason).orElse(null),
                lastLock.map(LockAnswer::isIncomplete).orElse(false));
    }

    private static List<AppEvidence> decode(DeliverDeviceEvidenceCommand command) {
        try {
            return command.getEvidences().stream()
                    .map(evidence -> new AppEvidence(
                            evidence.getClientRef(),
                            evidence.getKind(),
                            SignedValue.of(evidence.getSignedPayload(), evidence.getSignature())))
                    .toList();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
    }

    /** 여러 요청의 증거를 함께 보냈으면 번호가 가장 뒤인, 곧 가장 나중에 한 대여 요청을 준다. */
    private @Nullable ReadRentRequestResult findOwnRequest(String userId, List<ReadEvidence> evidences) {
        return evidences.stream()
                .flatMap(ReadEvidence::requestIds)
                .distinct()
                .map(id -> rentRequests.find(userId, id))
                .flatMap(Optional::stream)
                .max(Comparator.comparing(ReadRentRequestResult::rentRequestId))
                .orElse(null);
    }
}
