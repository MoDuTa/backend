package com.moduta.fieldops.application.port;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 센터별 노선 최적화 계산 포트(D-FOP-27, D-FOP-33, T08 v1.1). */
public interface RouteSolver {
    RouteSolveResult solve(RouteSolveRequest request);

    enum SolveMode {
        FULL,
        PARTIAL
    }

    enum SolveStatus {
        OK,
        IDLE,
        NO_VEHICLE,
        TIMEOUT,
        NO_SOLUTION
    }

    enum TaskWorkType {
        NORMAL_COLLECT,
        NORMAL_DEPLOY,
        BROKEN_RECOVER,
        CENTER_UNLOAD
    }

    enum PlaceType {
        STATION,
        CENTER
    }

    enum UnassignedReason {
        NO_DRIVER,
        COOLDOWN,
        CANDIDATE_LIMIT,
        TIME_LIMIT,
        NO_SOLUTION,
        UNASSIGNED
    }

    record Coordinate(double latitude, double longitude) {
        public Coordinate {
            if (!Double.isFinite(latitude) || latitude < -90.0 || latitude > 90.0) {
                throw new IllegalArgumentException("invalid latitude: " + latitude);
            }
            if (!Double.isFinite(longitude) || longitude < -180.0 || longitude > 180.0) {
                throw new IllegalArgumentException("invalid longitude: " + longitude);
            }
        }
    }

    record DriverState(
            String driverId,
            Coordinate startLocation,
            int normalLoad,
            int brokenLoad,
            int remainingShiftSeconds,
            @Nullable OffsetDateTime scheduledDepartureAt,
            boolean hasStartedWorkInSession,
            Set<String> cooldownStationIds,
            @Nullable String lockedNodeId) {
        public DriverState {
            if (normalLoad < 0 || brokenLoad < 0) {
                throw new IllegalArgumentException("load must be >= 0");
            }
            if (remainingShiftSeconds < 0) {
                throw new IllegalArgumentException("remainingShiftSeconds must be >= 0");
            }
            cooldownStationIds = Set.copyOf(cooldownStationIds);
        }
    }

    record TaskNode(
            String nodeId,
            String stationId,
            Coordinate location,
            TaskWorkType workType,
            int quantity,
            int priority,
            boolean previous,
            int serviceSeconds) {
        public TaskNode {
            if (quantity <= 0) {
                throw new IllegalArgumentException("quantity must be > 0");
            }
            if (priority < 1 || priority > 3) {
                throw new IllegalArgumentException("priority must be between 1 and 3");
            }
            if (serviceSeconds < 0) {
                throw new IllegalArgumentException("serviceSeconds must be >= 0");
            }
            if (workType == TaskWorkType.CENTER_UNLOAD) {
                throw new IllegalArgumentException("CENTER_UNLOAD is created internally per driver");
            }
        }

        public static TaskNode of(
                String nodeId,
                String stationId,
                Coordinate location,
                TaskWorkType workType,
                int quantity,
                int priority,
                boolean previous) {
            return new TaskNode(nodeId, stationId, location, workType, quantity, priority, previous, quantity * 60);
        }
    }

    record RouteSolveRequest(
            String centerId,
            Coordinate centerLocation,
            OffsetDateTime now,
            SolveMode mode,
            List<DriverState> drivers,
            List<TaskNode> tasks) {
        public RouteSolveRequest {
            drivers = List.copyOf(drivers);
            tasks = List.copyOf(tasks);
        }
    }

    record PlannedTask(@Nullable String nodeId, TaskWorkType workType, int quantity, int priority) {}

    record PlannedVisit(
            PlaceType placeType, @Nullable String stationId, OffsetDateTime etaAt, List<PlannedTask> tasks) {
        public PlannedVisit {
            tasks = List.copyOf(tasks);
        }
    }

    /**
     * 기사별 계산 결과. {@code totalDistanceMeters}와 {@code totalTravelSeconds}는
     * 방문이 1건 이상일 때 마지막 방문지에서 소속 센터 복귀 구간까지 포함한 왕복 합계다.
     */
    record DriverRoute(
            String driverId,
            List<TaskNode> selectedNodes,
            List<PlannedVisit> visits,
            long totalDistanceMeters,
            long totalTravelSeconds) {
        public DriverRoute {
            selectedNodes = List.copyOf(selectedNodes);
            visits = List.copyOf(visits);
        }
    }

    record UnassignedTask(
            String nodeId, String stationId, TaskWorkType workType, int quantity, UnassignedReason reason) {}

    record RouteSolveResult(
            SolveStatus status, List<DriverRoute> routes, List<UnassignedTask> unassigned, int candidateCount) {
        public RouteSolveResult {
            routes = List.copyOf(routes);
            unassigned = List.copyOf(unassigned);
        }
    }
}
