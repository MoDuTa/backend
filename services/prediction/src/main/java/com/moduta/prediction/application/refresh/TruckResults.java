package com.moduta.prediction.application.refresh;

import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.PredictionEventPort;
import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.domain.refresh.AnswerRows;
import com.moduta.prediction.domain.refresh.CallCounts;
import com.moduta.prediction.domain.refresh.CheckedAnswer;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.OmissionReason;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.refresh.PredictionStateRepository;
import com.moduta.prediction.domain.refresh.RefreshInput;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import com.moduta.prediction.domain.refresh.RequestType;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.domain.refresh.StationHold;
import com.moduta.prediction.domain.relocation.CenterPlanStateRepository;
import com.moduta.prediction.domain.relocation.CenterTargets;
import com.moduta.prediction.domain.relocation.CurrentPlan;
import com.moduta.prediction.domain.relocation.Direction;
import com.moduta.prediction.domain.relocation.FullPlanCheck;
import com.moduta.prediction.domain.relocation.RelocationPlan;
import com.moduta.prediction.domain.relocation.RelocationPlanRepository;
import com.moduta.prediction.domain.relocation.TruckGoal;
import com.moduta.prediction.domain.relocation.TruckTargetRepository;
import com.moduta.prediction.domain.relocation.TruckTargetsCheck;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 트럭 응답의 확인과 저장. 전체 계획이면 센터마다 EV-PRD-02를, 전체 목표면 EV-PRD-03을 보낸다. */
@Component
@RequiredArgsConstructor
class TruckResults {

    private final RefreshTiming timing;
    private final RelocationPlanRepository plans;
    private final TruckTargetRepository truckTargets;
    private final CenterPlanStateRepository planStates;
    private final PredictionStateRepository state;
    private final PredictionEventPort events;

    CheckedResult check(PredictionRequest request, ApiReply<TruckValue> reply) {
        RefreshInput input = request.input();
        AnswerRows<TruckValue> rows = AnswerRows.match(input.stations(), reply.answers());
        if (input.requestType() == RequestType.FULL_PLAN) {
            return new FullPlan(
                    request.policySeq(),
                    FullPlanCheck.check(input.stations(), rows, input.baseAt(), timing.validUntil(input.baseAt())));
        }
        Map<String, CurrentPlan> currentPlans = input.centers().stream()
                .map(center -> center.currentPlan())
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(CurrentPlan::centerId, Function.identity()));
        return new Targets(request.policySeq(), TruckTargetsCheck.check(rows, currentPlans));
    }

    private static int countMoves(List<TruckGoal> goals) {
        return (int) goals.stream()
                .filter(goal -> goal.direction() != Direction.NONE)
                .count();
    }

    /** 전체 계획. 목표가 모두 보류돼도 재고 기준이 있으면 저장하고 보낸다(E12, D-PRD-42). */
    @RequiredArgsConstructor
    private final class FullPlan implements CheckedResult {

        private final long policySeq;
        private final CheckedAnswer<RelocationPlan> answer;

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
                boolean isRecovery = !timing.isPlanBoundary(period.baseAt());
                for (RelocationPlan plan : answer.results()) {
                    plans.save(period.baseAt(), plan, period.validUntil(), isRecovery);
                    planStates.savePlanIfNewer(plan.centerId(), plan.planId(), policySeq, period.baseAt());
                    events.publishRelocationPlan(period, plan);
                }
                planStates.deleteExcept(
                        answer.results().stream().map(RelocationPlan::centerId).toList());
                state.saveFullPlanNeeded(false);
                state.saveTruckSavedIfNewer(period.baseAt());
            }
            List<TruckGoal> goals = answer.results().stream()
                    .flatMap(plan -> plan.goals().stream())
                    .toList();
            int standardCount = answer.results().stream()
                    .mapToInt(plan -> plan.standards().size())
                    .sum();
            return new CallCounts(goals.size(), answer.holds().size(), standardCount, countMoves(goals), 0);
        }
    }

    /** 전체 목표. 다른 계획의 목표가 온 센터가 있으면 다음 회차에 전체 계획을 요청한다(E6). */
    @RequiredArgsConstructor
    private final class Targets implements CheckedResult {

        private final long policySeq;
        private final CheckedAnswer<CenterTargets> answer;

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
            for (CenterTargets targets : answer.results()) {
                truckTargets.save(period.baseAt(), targets, period.validFrom(), period.validUntil());
                planStates.saveTargetIfNewer(targets.centerId(), targets.planId(), policySeq, period.baseAt());
                events.publishTruckTargets(period, targets);
            }
            if (!isEmpty()) {
                state.saveTruckSavedIfNewer(period.baseAt());
            }
            if (answer.omissions().stream().anyMatch(row -> row.reason() == OmissionReason.PLAN_MISMATCH)) {
                state.saveFullPlanNeeded(true);
            }
            List<TruckGoal> goals = answer.results().stream()
                    .flatMap(targets -> targets.goals().stream())
                    .toList();
            return new CallCounts(goals.size(), answer.holds().size(), 0, countMoves(goals), 0);
        }
    }
}
