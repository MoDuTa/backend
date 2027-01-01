package com.moduta.prediction.domain.mileage;

import com.moduta.prediction.domain.refresh.AnswerRows;
import com.moduta.prediction.domain.refresh.CheckedAnswer;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.OmissionReason;
import com.moduta.prediction.domain.refresh.ReasonCodes;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.MileageValue;
import com.moduta.prediction.domain.refresh.StationHold;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 마일리지 응답의 값을 확인한다(F-PRD-05 5단계). 금액이 0 이상인지만 보고 AI가 준 값을 고치지 않는다. */
public final class MileageCheck {

    private MileageCheck() {}

    public static CheckedAnswer<MileagePolicy> check(AnswerRows<MileageValue> answer) {
        List<MileagePolicy> results = new ArrayList<>();
        List<StationHold> holds = new ArrayList<>();
        List<Omission> omissions = new ArrayList<>(answer.omissions());
        answer.rows().forEach((station, row) -> {
            if (!row.isAvailable()) {
                holds.add(StationHold.of(station.stationId(), row.reason()));
                return;
            }
            policy(row)
                    .ifPresentOrElse(
                            results::add,
                            () -> omissions.add(Omission.ofStation(
                                    OmissionReason.BAD_VALUE, station.centerId(), station.stationId())));
        });
        return new CheckedAnswer<>(results, holds, omissions);
    }

    private static Optional<MileagePolicy> policy(StationAnswer<MileageValue> row) {
        MileageValue value = row.value();
        String policy = row.policy();
        String version = row.version();
        if (value == null || policy == null || version == null) {
            return Optional.empty();
        }
        Integer rentAmount = value.rentAmount();
        Integer returnAmount = value.returnAmount();
        if (rentAmount == null || returnAmount == null || rentAmount < 0 || returnAmount < 0) {
            return Optional.empty();
        }
        return Optional.of(new MileagePolicy(
                row.stationId(), rentAmount, returnAmount, policy, version, ReasonCodes.cut(row.reason())));
    }
}
