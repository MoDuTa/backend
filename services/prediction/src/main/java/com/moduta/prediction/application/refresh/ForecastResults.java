package com.moduta.prediction.application.refresh;

import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.domain.forecast.Forecast;
import com.moduta.prediction.domain.forecast.ForecastCheck;
import com.moduta.prediction.domain.forecast.ForecastRepository;
import com.moduta.prediction.domain.refresh.AnswerRows;
import com.moduta.prediction.domain.refresh.CallCounts;
import com.moduta.prediction.domain.refresh.CheckedAnswer;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.refresh.StationAnswer.ForecastValue;
import com.moduta.prediction.domain.refresh.StationHold;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 수요 예측 응답의 확인과 저장. 이벤트는 없다. */
@Component
@RequiredArgsConstructor
class ForecastResults {

    private final ForecastRepository forecasts;

    CheckedResult check(PredictionRequest request, ApiReply<ForecastValue> reply) {
        return new Result(
                request.policySeq(),
                ForecastCheck.check(AnswerRows.match(request.input().stations(), reply.answers())));
    }

    @RequiredArgsConstructor
    private final class Result implements CheckedResult {

        private final long policySeq;
        private final CheckedAnswer<Forecast> answer;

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
            forecasts.save(period.baseAt(), answer.results());
            int stationCount = answer.results().size() / ForecastCheck.HORIZONS.size();
            return new CallCounts(stationCount, answer.holds().size(), 0, 0, 0);
        }
    }
}
