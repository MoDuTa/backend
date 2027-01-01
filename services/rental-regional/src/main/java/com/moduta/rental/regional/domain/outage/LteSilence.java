package com.moduta.rental.regional.domain.outage;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 지자체에서 LTE가 함께 끊긴 정도(기능명세서 0.5 지자체 통신 장애 기준).
 *
 * @param bikeCount 비율을 세는 자전거 수
 * @param silentCount 그 가운데 LTE가 끊긴 자전거 수
 * @param latestSince 끊긴 자전거들의 마지막 수신 가운데 가장 늦은 시각. 끊긴 자전거가 없으면 null
 */
public record LteSilence(
        int bikeCount, int silentCount, @Nullable OffsetDateTime latestSince) {

    private static final int START_PERCENT = 10;
    private static final int START_COUNT = 30;
    private static final int END_PERCENT = 5;

    public boolean isOutageStarted() {
        return silentCount >= START_COUNT && silentCount * 100 >= bikeCount * START_PERCENT;
    }

    /** 시작 기준 바로 아래에서 시작과 끝이 되풀이되지 않게 더 낮은 비율로 본다. */
    public boolean isOutageEnded() {
        return silentCount == 0 || silentCount * 100 < bikeCount * END_PERCENT;
    }
}
