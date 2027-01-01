package com.moduta.prediction.application.port;

import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.StationAnswer;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 예측 API 하나를 부른 결과. 다시 시도한 것까지 합친 하나다.
 *
 * @param attemptCount 부른 횟수
 * @param responseMs 마지막 호출의 응답 시간
 * @param answers 대여소마다의 결과. 실패했으면 비어 있다
 * @param failure 실패 사유. 형식이 맞는 응답을 받았으면 null
 */
public record ApiReply<V>(
        int attemptCount,
        int responseMs,
        List<StationAnswer<V>> answers,
        @Nullable CallReason failure) {}
