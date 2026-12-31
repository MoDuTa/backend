package com.moduta.rental.regional.application.port;

import java.util.List;
import java.util.Map;

/** 같은 지역 station이 가진 대여소 이름(API-STN-16). 대여소 사본에는 이름이 없다(D-RNT-230). */
public interface StationNamePort {

    /** 대여소 번호마다의 이름. station에 없는 대여소는 빠진다. 한 번에 500곳까지 묻는다. */
    Map<String, String> getNames(List<String> stationIds);
}
