package com.moduta.prediction.application.refresh;

import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.PredictionEventPort;
import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.domain.mileage.MileageCheck;
import com.moduta.prediction.domain.mileage.MileagePolicy;
import com.moduta.prediction.domain.mileage.MileagePolicyRepository;
import com.moduta.prediction.domain.refresh.AnswerRows;
import com.moduta.prediction.domain.refresh.CallCounts;
import com.moduta.prediction.domain.refresh.CheckedAnswer;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.refresh.StationAnswer.MileageValue;
import com.moduta.prediction.domain.refresh.StationHold;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 마일리지 응답의 확인과 저장. 하나라도 저장하면 예측 대상 대여소를 모두 담아 EV-PRD-01을 보낸다(D-PRD-41). */
@Component
@RequiredArgsConstructor
class MileageResults {

    private final MileagePolicyRepository policies;
    private final PredictionEventPort events;

    /**
     * 값을 확인한다.
     *
     * @param targetStationIds 담당 센터를 몰라 입력에서 뺀 것까지 예측 대상 대여소 전부
     */
    CheckedResult check(PredictionRequest request, List<String> targetStationIds, ApiReply<MileageValue> reply) {
        return new Result(
                request.policySeq(),
                targetStationIds,
                MileageCheck.check(AnswerRows.match(request.input().stations(), reply.answers())));
    }

    @RequiredArgsConstructor
    private final class Result implements CheckedResult {

        private final long policySeq;
        private final List<String> targetStationIds;
        private final CheckedAnswer<MileagePolicy> answer;

        @Override
        public boolean isEmpty() {
            return answer.results().isEmpty();
        }

        @Override
        public long policySeq() {
            return policySeq;
        }

        @Override
        public List<StationHold> holds() {
            return answer.holds();
        }

        @Override
        public List<Omission> omissions() {
            return answer.omissions();
        }

        @Override
        public CallCounts save(PolicyPeriod period) {
            if (!isEmpty()) {
                policies.save(period.baseAt(), answer.results());
                events.publishMileagePolicy(period, targetStationIds, answer.results());
            }
            int payCount = (int) answer.results().stream()
                    .filter(policy -> policy.isRentPaid() || policy.isReturnPaid())
                    .count();
            return new CallCounts(answer.results().size(), answer.holds().size(), 0, 0, payCount);
        }
    }
}
