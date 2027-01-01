package com.moduta.prediction.domain.export;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * 내보내기의 날짜와 기준값(기능명세서 0.5). 날짜는 한국 날짜다.
 *
 * @param uploadDeadline 대여소 기준정보 파일의 올리기 마감. AI 서버가 그날 파일을 쓰기 시작하는 시각보다 앞이다
 */
public record ExportSchedule(LocalTime uploadDeadline) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final int PAST_DAYS = 7;
    private static final Duration CHANGE_MARGIN = Duration.ofMinutes(10);

    public LocalDate dateOf(OffsetDateTime time) {
        return time.atZoneSameInstant(KOREA).toLocalDate();
    }

    public OffsetDateTime startOf(LocalDate date) {
        return date.atStartOfDay(KOREA).toOffsetDateTime();
    }

    /** 실패했거나 실행하지 못한 예측 오차 자료를 나중에 만드는 가장 이른 대상 날짜 */
    public LocalDate pastFrom(LocalDate today) {
        return today.minusDays(PAST_DAYS);
    }

    public boolean isUploadClosed(LocalDate today, OffsetDateTime now) {
        return !now.isBefore(today.atTime(uploadDeadline).atZone(KOREA).toOffsetDateTime());
    }

    /** 이 시각 뒤에 바뀐 사본이 있으면 다시 올린다. 지난번에 읽을 때 커밋되지 않았던 변경까지 잡으려고 앞당긴다(ERD 3.21). */
    public OffsetDateTime changedSince(OffsetDateTime lastStartedAt) {
        return lastStartedAt.minus(CHANGE_MARGIN);
    }
}
