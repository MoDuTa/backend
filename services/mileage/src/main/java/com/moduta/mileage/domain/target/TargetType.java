package com.moduta.mileage.domain.target;

/** station_target.target_type 값. */
public enum TargetType {
    NONE,
    RENT,
    RETURN,
    BOTH;

    public static TargetType fromAmounts(int expectedRent, int expectedReturn) {
        if (expectedRent > 0 && expectedReturn > 0) {
            return BOTH;
        }
        if (expectedRent > 0) {
            return RENT;
        }
        if (expectedReturn > 0) {
            return RETURN;
        }
        return NONE;
    }
}
