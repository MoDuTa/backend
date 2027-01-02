package com.moduta.prediction.application.port;

import java.util.Map;

/** 대여소 공개 자료 번호의 원본인 같은 지역 integration(API-ITG-11). */
public interface StationNumberPort {

    /**
     * 공개 자료 번호가 확인된 대여소와 그 번호. 번호가 비어 온 대여소는 들어 있지 않다.
     *
     * @throws RuntimeException 답하지 않거나 응답이 계약과 다를 때. 한 줄만 잘못돼도 전체를 쓰지 않는다(F-PRD-08 E3)
     */
    Map<String, String> getNumbers();
}
