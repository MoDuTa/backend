package com.moduta.prediction.domain.refresh;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 응답의 줄을 요청한 대여소와 맞춘 것. 순서가 아니라 대여소 번호로 맞추고, 요청하지 않은 대여소의 줄은 쓰지 않는다.
 *
 * @param rows 한 번씩만 온 대여소의 결과. 요청한 순서다
 * @param omissions 응답에 없거나 두 번 온 대여소(F-PRD-05 E7)
 */
public record AnswerRows<V>(Map<StationInput, StationAnswer<V>> rows, List<Omission> omissions) {

    public static <V> AnswerRows<V> match(List<StationInput> stations, List<StationAnswer<V>> answers) {
        Map<String, List<StationAnswer<V>>> answersByStation =
                answers.stream().collect(Collectors.groupingBy(StationAnswer::stationId));
        Map<StationInput, StationAnswer<V>> rows = new LinkedHashMap<>();
        List<Omission> omissions = new ArrayList<>();
        for (StationInput station : stations) {
            List<StationAnswer<V>> found = answersByStation.getOrDefault(station.stationId(), List.of());
            if (found.size() == 1) {
                rows.put(station, found.getFirst());
            } else {
                omissions.add(Omission.ofStation(
                        found.isEmpty() ? OmissionReason.NOT_IN_RESPONSE : OmissionReason.DUPLICATE,
                        station.centerId(),
                        station.stationId()));
            }
        }
        return new AnswerRows<>(rows, omissions);
    }
}
