package com.moduta.rental.regional.domain.request;

import com.moduta.rental.regional.domain.device.Position;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jspecify.annotations.Nullable;

/** 해시에 넣는 신고 위치(ERD 3.21). 저장하는 자리까지 반올림해 모두 적어 {@code 37.5665}와 {@code 37.56650}을 같은 값으로 본다. */
public final class PositionText {

    private static final int SCALE = 7;

    private PositionText() {}

    public static @Nullable String latitude(@Nullable Position position) {
        return position == null ? null : text(position.latitude());
    }

    public static @Nullable String longitude(@Nullable Position position) {
        return position == null ? null : text(position.longitude());
    }

    private static String text(BigDecimal degrees) {
        return degrees.setScale(SCALE, RoundingMode.HALF_UP).toPlainString();
    }
}
