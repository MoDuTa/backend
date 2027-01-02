package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.DeviceEventType;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.device.EventRef;
import com.moduta.rental.regional.domain.device.NotExecutedProof;
import com.moduta.rental.regional.domain.lock.LockJudgementRepository;
import com.moduta.rental.regional.domain.lock.LockJudgementRepository.LockAnswer;
import com.moduta.rental.regional.domain.rental.RentalQueryRepository;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 전달한 증거로 잠기거나 풀린 본인의 대여와 마지막 잠금의 판정을 찾는다(API-RNT-04 응답). 다른 사람의 대여는 주지 않는다. */
@Component
@RequiredArgsConstructor
class DeliveredRentals {

    private final RentalQueryRepository rentals;
    private final BikeCopyRepository bikes;
    private final TempUnlockRequestRepository tempUnlocks;
    private final LockJudgementRepository judgements;

    /** 여러 대여면 번호가 가장 뒤인, 곧 가장 나중에 한 대여를 준다. 확정하지 않은 대여 요청이면 대여가 없다. */
    Optional<RentalRecord> findRental(String userId, Collection<ReadEvidence> evidences) {
        Set<String> rentalIds = events(evidences)
                .filter(event -> event.type() == DeviceEventType.LOCK_RESULT || isTempUnlock(event))
                .flatMap(event -> Stream.ofNullable(event.rentalId()))
                .collect(Collectors.toCollection(HashSet::new));
        rentalIds.addAll(tempUnlocks.findRentalIds(
                evidences.stream().flatMap(DeliveredRentals::answeredIds).collect(Collectors.toSet())));
        return rentalIds.stream()
                .sorted(Comparator.reverseOrder())
                .flatMap(id -> rentals.findMine(id, userId).stream())
                .findFirst();
    }

    /**
     * 본인 대여의 마지막 잠금을 처음 판정한 값. 이미 처리한 잠금을 다시 보내도 같은 값을 준다.
     *
     * <p>단말이 바뀌었으면 순번을 비교할 수 없어 지금 달린 단말의 잠금을 뒤로 본다(부록 B.1).
     *
     * @param bikeNo 앱이 증거를 받은 자전거
     */
    Optional<LockAnswer> findLastLock(String userId, String bikeNo, Collection<ReadEvidence> evidences) {
        Set<DeviceKey> currentKeys = evidences.stream()
                .map(ReadEvidence::key)
                .distinct()
                .filter(key -> bikes.isCurrentKey(bikeNo, key.bytes()))
                .collect(Collectors.toSet());
        return evidences.stream()
                .flatMap(evidence -> evidence.events().stream()
                        .flatMap(received -> Stream.ofNullable(received.event()))
                        .filter(event -> event.type() == DeviceEventType.LOCK_RESULT && event.rentalId() != null)
                        .map(event -> new SentLock(
                                Objects.requireNonNull(event.rentalId()),
                                currentKeys.contains(evidence.key()),
                                new EventRef(evidence.key(), event.eventSeq()))))
                .sorted(Comparator.comparing(SentLock::rentalId)
                        .thenComparing(SentLock::isCurrentDevice)
                        .thenComparingLong(lock -> lock.ref().eventSeq())
                        .reversed())
                .filter(lock -> rentals.findMine(lock.rentalId(), userId).isPresent())
                .findFirst()
                .flatMap(lock -> judgements.findAnswer(lock.ref()));
    }

    /** 보낸 증거에 담긴 잠금 */
    private record SentLock(String rentalId, boolean isCurrentDevice, EventRef ref) {}

    /** 해제한 결과를 답한 단말 응답이나 미실행 증명의 요청 번호. 세션 종료 증거는 해제 결과가 아니다(D-RNT-165). */
    private static Stream<String> answeredIds(ReadEvidence evidence) {
        return Stream.concat(
                Stream.ofNullable(evidence.response())
                        .filter(response -> response.purpose() == DeviceResponse.Purpose.TEMP_UNLOCK)
                        .map(DeviceResponse::requestId),
                Stream.ofNullable(evidence.proof()).map(NotExecutedProof::requestId));
    }

    private static boolean isTempUnlock(DeviceEvent event) {
        return event.type() == DeviceEventType.TEMP_UNLOCK || (event.requestId() != null && !event.isRentUnlock());
    }

    private static Stream<DeviceEvent> events(Collection<ReadEvidence> evidences) {
        return evidences.stream()
                .flatMap(evidence -> evidence.events().stream())
                .flatMap(received -> Stream.ofNullable(received.event()));
    }
}
