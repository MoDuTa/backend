package com.moduta.rental.regional.domain.lock;

import com.moduta.rental.regional.domain.device.LockRecord.Fix;
import com.moduta.rental.regional.domain.device.Position;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * 잠근 곳의 위치(R-RNT-09 4번). 위치 하나가 튀어도 판정이 바뀌지 않게 가운데 값을 쓴다.
 *
 * @param usableCount 수평 오차가 기준 이하인 위치의 수
 * @param center 쓸 수 있는 위치의 위도·경도 각각의 가운데 값. 위치가 모자라면 null
 */
public record LockPosition(int usableCount, @Nullable Position center) {

    /** 판정에 쓰는 위치의 수평 오차(기능명세서 0.5) */
    private static final BigDecimal MAX_ERROR_M = BigDecimal.valueOf(50);

    /** 가운데 위치를 구하는 데 필요한 위치의 수(기능명세서 0.5) */
    private static final int MIN_COUNT = 3;

    private static final double EARTH_RADIUS_M = 6_371_000;

    public static LockPosition of(List<Fix> fixes) {
        List<Position> usable = fixes.stream()
                .filter(fix -> fix.horizontalErrorM().compareTo(MAX_ERROR_M) <= 0)
                .map(Fix::position)
                .toList();
        @Nullable
        Position center = usable.size() < MIN_COUNT
                ? null
                : new Position(median(usable, Position::latitude), median(usable, Position::longitude));
        return new LockPosition(usable.size(), center);
    }

    /** 가운데 위치에서 {@code to}까지의 거리(m). 올림하므로 기준 거리와 비교해도 결과가 같다. 가운데 위치가 없으면 null이다. */
    public @Nullable Integer distanceTo(Position to) {
        if (center == null) {
            return null;
        }
        double fromLatitude = Math.toRadians(center.latitude().doubleValue());
        double toLatitude = Math.toRadians(to.latitude().doubleValue());
        double latitudeGap = toLatitude - fromLatitude;
        double longitudeGap =
                Math.toRadians(to.longitude().doubleValue() - center.longitude().doubleValue());
        double haversine = Math.pow(Math.sin(latitudeGap / 2), 2)
                + Math.cos(fromLatitude) * Math.cos(toLatitude) * Math.pow(Math.sin(longitudeGap / 2), 2);
        return (int) Math.ceil(2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(haversine))));
    }

    private static BigDecimal median(List<Position> positions, Function<Position, BigDecimal> axis) {
        List<BigDecimal> sorted = positions.stream().map(axis).sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1
                ? sorted.get(middle)
                : sorted.get(middle - 1).add(sorted.get(middle)).divide(BigDecimal.TWO, 7, RoundingMode.HALF_UP);
    }
}
