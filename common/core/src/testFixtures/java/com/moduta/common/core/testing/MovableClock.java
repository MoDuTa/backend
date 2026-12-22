package com.moduta.common.core.testing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** 시험에서 옮길 수 있는 시계. {@code Clock} 빈 대신 넣어 기한을 기다리지 않고 시험한다. */
public final class MovableClock extends Clock {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final ZoneId zone;
    private volatile Instant now;

    private MovableClock(Instant now, ZoneId zone) {
        this.now = now;
        this.zone = zone;
    }

    /** @param koreanDateTime 한국 시각({@code 2026-12-22T09:00:00}) */
    public static MovableClock at(String koreanDateTime) {
        return new MovableClock(
                LocalDateTime.parse(koreanDateTime).atZone(SEOUL).toInstant(), SEOUL);
    }

    public void moveTo(ZonedDateTime time) {
        now = time.toInstant();
    }

    public void advance(Duration duration) {
        now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId other) {
        return new MovableClock(now, other);
    }

    @Override
    public Instant instant() {
        return now;
    }
}
