package com.moduta.fieldops.infra.solver;

import com.google.ortools.constraintsolver.FirstSolutionStrategy;
import com.google.ortools.constraintsolver.LocalSearchMetaheuristic;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** F-FOP-09 OR-Tools 노선 계산기 설정값(D-FOP-27, D-FOP-33, T08 v1.1). */
@ConfigurationProperties(prefix = "moduta.field-ops.solver")
public record RouteSolverProperties(
        @DefaultValue("seoul-t08-review-v1") String profile,
        @DefaultValue("PARALLEL_CHEAPEST_INSERTION") String firstSolutionStrategy,
        @DefaultValue("GREEDY_DESCENT") String localSearchMetaheuristic,
        @DefaultValue("5") int splitSize,
        @DefaultValue("432") int fullCandidateLimit,
        @DefaultValue("108") int partialCandidateLimit,
        @DefaultValue("3") int partialHeadSize,
        @DefaultValue("100") long fullSearchTimeLimitMs,
        @DefaultValue("100") long partialSearchTimeLimitMs,
        @DefaultValue("5") long solutionLimit,
        @DefaultValue("1.3") double roadDetourFactor,
        @DefaultValue("20.0") double truckSpeedKmh,
        @DefaultValue("60") long serviceSecondsPerBike,
        @DefaultValue("7200") long maxHorizonSeconds,
        @DefaultValue("10000000") long urgentPenaltyPerBike,
        @DefaultValue("1000000") long brokenPenaltyPerBike,
        @DefaultValue("100000") long normalPenaltyPerBike,
        @DefaultValue("500") long previousNodeBonusPenalty,
        @DefaultValue("100") long legsSpanCostCoefficient,
        @DefaultValue("false") boolean enableIntermediateCenterUnload) {

    public static final int MAX_TRUCK_CAPACITY = 15;

    public RouteSolverProperties {
        if (profile == null || profile.isBlank()) {
            throw new IllegalArgumentException("profile must not be blank");
        }
        validateFirstSolutionStrategy(firstSolutionStrategy);
        validateLocalSearchMetaheuristic(localSearchMetaheuristic);
        requirePositive(splitSize, "splitSize");
        requirePositive(fullCandidateLimit, "fullCandidateLimit");
        requirePositive(partialCandidateLimit, "partialCandidateLimit");
        requirePositive(partialHeadSize, "partialHeadSize");
        requirePositive(fullSearchTimeLimitMs, "fullSearchTimeLimitMs");
        requirePositive(partialSearchTimeLimitMs, "partialSearchTimeLimitMs");
        requireNonNegative(solutionLimit, "solutionLimit");
        requireFinitePositive(roadDetourFactor, "roadDetourFactor");
        requireFinitePositive(truckSpeedKmh, "truckSpeedKmh");
        requirePositive(serviceSecondsPerBike, "serviceSecondsPerBike");
        requirePositive(maxHorizonSeconds, "maxHorizonSeconds");
        requirePositive(urgentPenaltyPerBike, "urgentPenaltyPerBike");
        requirePositive(brokenPenaltyPerBike, "brokenPenaltyPerBike");
        requirePositive(normalPenaltyPerBike, "normalPenaltyPerBike");
        requireNonNegative(previousNodeBonusPenalty, "previousNodeBonusPenalty");
        requireNonNegative(legsSpanCostCoefficient, "legsSpanCostCoefficient");
    }

    /** 서울 T08 v1.1 기본 설정. */
    public static RouteSolverProperties defaults() {
        return new RouteSolverProperties(
                "seoul-t08-review-v1",
                "PARALLEL_CHEAPEST_INSERTION",
                "GREEDY_DESCENT",
                5,
                432,
                108,
                3,
                100L,
                100L,
                5L,
                1.3,
                20.0,
                60L,
                7_200L,
                10_000_000L,
                1_000_000L,
                100_000L,
                500L,
                100L,
                false);
    }

    private static void validateFirstSolutionStrategy(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("firstSolutionStrategy must not be blank");
        }
        try {
            FirstSolutionStrategy.Value.valueOf(name);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unsupported firstSolutionStrategy: " + name, e);
        }
    }

    private static void validateLocalSearchMetaheuristic(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("localSearchMetaheuristic must not be blank");
        }
        try {
            LocalSearchMetaheuristic.Value.valueOf(name);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unsupported localSearchMetaheuristic: " + name, e);
        }
    }

    private static void requirePositive(long value, String field) {
        if (value <= 0L) {
            throw new IllegalArgumentException(field + " must be > 0, got " + value);
        }
    }

    private static void requireNonNegative(long value, String field) {
        if (value < 0L) {
            throw new IllegalArgumentException(field + " must be >= 0, got " + value);
        }
    }

    private static void requireFinitePositive(double value, String field) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(field + " must be finite and > 0, got " + value);
        }
    }
}
