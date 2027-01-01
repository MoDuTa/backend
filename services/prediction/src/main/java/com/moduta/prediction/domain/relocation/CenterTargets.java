package com.moduta.prediction.domain.relocation;

import java.util.List;

/** 전체 목표에서 저장할 센터 하나의 트럭 목표. 보류되거나 빠진 대여소는 들어 있지 않다. */
public record CenterTargets(String centerId, String planId, List<TruckGoal> goals) {}
