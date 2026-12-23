package com.moduta.rental.regional.domain.copy;

/**
 * 사본에 있는 자전거의 값 중 새 값과 비교할 것.
 *
 * @param isOperable 운영 중이고 단말 공개키가 있는지. {@link BikeSnapshot#isOperable()}와 같은 기준이다
 */
public record BikeCopy(long version, boolean isOperable) {}
