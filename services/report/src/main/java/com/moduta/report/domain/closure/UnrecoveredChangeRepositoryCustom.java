package com.moduta.report.domain.closure;

import java.time.Instant;

/** F-RPT-07 장기 미회수 변경 이력 중복 방지 INSERT 확장. */
public interface UnrecoveredChangeRepositoryCustom {

    int insertIfAbsent(String bikeNo, long changeSeq, boolean unrecovered, Instant changedAt);
}
