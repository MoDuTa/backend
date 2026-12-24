package com.moduta.policy.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** F-POL-05 플랫폼 약관과 F-POL-07 지자체 운영 정책에 공통으로 적용하는 최소 고지 기간. */
@Component
public record NoticePeriods(
        @Value("${moduta.policy.notice.general-days}") int generalDays,
        @Value("${moduta.policy.notice.adverse-days}") int adverseDays) {
    public NoticePeriods {
        if (generalDays < 0 || generalDays > 90 || adverseDays < 0 || adverseDays > 90) {
            throw new IllegalArgumentException("최소 고지 기간은 예약 가능한 0~90일 범위여야 합니다.");
        }
    }
}
