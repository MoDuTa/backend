package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.rent.evidence.EvidencePass;
import com.moduta.rental.regional.application.rent.evidence.OpenEvidenceJudge;
import com.moduta.rental.regional.application.rent.evidence.OpenEvidenceJudge.Verdict;
import com.moduta.rental.regional.application.ride.TempUnlockJudge;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.device.DeviceEventRepository;
import com.moduta.rental.regional.domain.device.UnlockRecord;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 상태 보고와 단말 응답에 실린 요청별 해제 실행 기록을 판정한다(R-RNT-04). 부르기 전에 대여 요청과 대여를 잠근다. */
@Component
@RequiredArgsConstructor
class UnlockRecordJudge {

    private final RentRequestRepository rentRequests;
    private final BikeUsageRepository usages;
    private final DeviceEventRepository deviceEvents;
    private final OpenEvidenceJudge openEvidences;
    private final TempUnlockRequestRepository tempUnlocks;
    private final TempUnlockJudge unlocks;

    /**
     * 기록 하나를 판정한다. 이 자전거로 했거나 이 단말이 승인한 대여가 아니면 보지 않는다.
     *
     * @param isOpen 기록과 함께 알린 잠금 상태가 열림인지
     * @param origin 이상 건의 근거에 적을 출처
     * @return 확정을 미뤘으면 거짓이다
     */
    boolean judge(EvidencePass pass, DeviceSource source, UnlockRecord unlock, boolean isOpen, String origin) {
        String requestId = unlock.requestId();
        List<String> tempLocked = tempUnlocks.findRentalIds(Set.of(requestId));
        if (!tempLocked.isEmpty()) {
            judgeTempUnlock(pass, source, tempLocked.getFirst(), unlock, isOpen);
            return true;
        }
        return rentRequests
                .findBikeNo(requestId, source.bikeNo(), source.key())
                .map(bikeNo -> judge(pass, bikeNo, unlock, isOpen && isOwnOpen(source, bikeNo, requestId), origin))
                .orElse(true);
    }

    private void judgeTempUnlock(
            EvidencePass pass, DeviceSource source, String rentalId, UnlockRecord unlock, boolean isOpen) {
        rentRequests
                .findBikeNo(rentalId, source.bikeNo(), source.key())
                .ifPresent(bikeNo ->
                        unlocks.judgeRecord(unlock, isOpen && isOwnOpen(source, bikeNo, rentalId), bikeNo, pass.now()));
    }

    private boolean judge(EvidencePass pass, String bikeNo, UnlockRecord unlock, boolean isOwnOpen, String origin) {
        String requestId = unlock.requestId();
        Map<String, Object> evidence =
                Map.of("origin", origin, "result", unlock.result().name());
        return switch (unlock.result()) {
            case OPEN_CONFIRMED ->
                openEvidences.judge(pass, requestId, unlock.deviceNonce(), evidence) != Verdict.DEFERRED;
            case SENSOR_ERROR -> {
                openEvidences.leaveSensorError(pass, requestId, bikeNo, evidence);
                yield true;
            }
            case NONE -> !unlock.isExecuted() || !isOwnOpen || judgeExecution(pass, unlock, evidence);
        };
    }

    /** 실행만 하고 열려 있으면 결과를 남기기 전에 재부팅한 것으로 본다. 해제 결과가 없으므로 해제 실행이 풀린 기록이 된다. */
    private boolean judgeExecution(EvidencePass pass, UnlockRecord unlock, Map<String, Object> evidence) {
        Verdict verdict = openEvidences.judge(pass, unlock.requestId(), unlock.deviceNonce(), evidence);
        if (verdict == Verdict.CONFIRMED) {
            deviceEvents.applyRentUnlockExec(unlock.requestId());
        }
        return verdict != Verdict.DEFERRED;
    }

    /** 열려 있는 것이 이 요청 때문일 수 있는지. 그 자전거에 다른 대여 요청이나 대여가 있으면 그것 때문에 열려 있다(D-RNT-218). */
    private boolean isOwnOpen(DeviceSource source, String bikeNo, String requestId) {
        if (!bikeNo.equals(source.bikeNo())) {
            return false;
        }
        BikeUsage usage = usages.get(bikeNo);
        return (usage.rentRequestId() == null || usage.rentRequestId().equals(requestId))
                && (usage.rentalId() == null || usage.rentalId().equals(requestId));
    }
}
