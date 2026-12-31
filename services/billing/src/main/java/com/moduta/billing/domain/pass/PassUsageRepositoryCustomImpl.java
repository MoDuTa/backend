package com.moduta.billing.domain.pass;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class PassUsageRepositoryCustomImpl implements PassUsageRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(PassUsage usage) {
        return jdbc.sql("""
                INSERT INTO pass_usage (rent_request_id, pass_id, user_id, tenant_id, status, marked_at)
                VALUES (:rentRequestId, :passId, :userId, :tenantId, :status, :markedAt)
                ON CONFLICT (rent_request_id) DO NOTHING
                """)
                .param("rentRequestId", usage.getRentRequestId())
                .param("passId", usage.getPassId())
                .param("userId", usage.getUserId())
                .param("tenantId", usage.getTenantId())
                .param("status", usage.getStatus().name())
                .param("markedAt", usage.getMarkedAt())
                .update();
    }

    @Override
    public int insertReleasedIfAbsent(String rentRequestId, String passId, PassOwner owner, OffsetDateTime closedAt) {
        return jdbc.sql("""
                INSERT INTO pass_usage (rent_request_id, pass_id, user_id, tenant_id, status, closed_at)
                VALUES (:rentRequestId, :passId, :userId, :tenantId, 'RELEASED', :closedAt)
                ON CONFLICT (rent_request_id) DO NOTHING
                """)
                .param("rentRequestId", rentRequestId)
                .param("passId", passId)
                .param("userId", owner.userId())
                .param("tenantId", owner.tenantId())
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public int releaseIfMarked(String rentRequestId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE pass_usage SET status = 'RELEASED', closed_at = :closedAt
                WHERE rent_request_id = :rentRequestId AND status = 'MARKED'
                """)
                .param("rentRequestId", rentRequestId)
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public int useIfNotRecorded(
            String rentRequestId, String rentalId, OffsetDateTime rideStartedAt, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE pass_usage
                SET status = 'USED', rental_id = :rentalId, ride_started_at = :rideStartedAt, is_confirm_held = false,
                    closed_at = :closedAt
                WHERE rent_request_id = :rentRequestId AND status IN ('MARKED', 'RELEASED')
                """)
                .param("rentRequestId", rentRequestId)
                .param("rentalId", rentalId)
                .param("rideStartedAt", rideStartedAt)
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public int keepRideIfNotRecorded(
            String rentRequestId, String rentalId, OffsetDateTime rideStartedAt, boolean isConfirmHeld) {
        return jdbc.sql("""
                UPDATE pass_usage
                SET rental_id = :rentalId, ride_started_at = :rideStartedAt, is_confirm_held = :isConfirmHeld
                WHERE rent_request_id = :rentRequestId AND status IN ('MARKED', 'RELEASED')
                """)
                .param("rentRequestId", rentRequestId)
                .param("rentalId", rentalId)
                .param("rideStartedAt", rideStartedAt)
                .param("isConfirmHeld", isConfirmHeld)
                .update();
    }

    @Override
    public int useHeldRides(String passId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE pass_usage SET status = 'USED', is_confirm_held = false, closed_at = :closedAt
                WHERE pass_id = :passId AND is_confirm_held
                """).param("passId", passId).param("closedAt", closedAt).update();
    }

    @Override
    public List<HeldRide> discardHeldRides(String passId) {
        return jdbc.sql("""
                UPDATE pass_usage SET is_confirm_held = false WHERE pass_id = :passId AND is_confirm_held
                RETURNING rent_request_id, rental_id, ride_started_at
                """)
                .param("passId", passId)
                .query((rs, row) -> new HeldRide(
                        rs.getString("rent_request_id"),
                        rs.getString("rental_id"),
                        rs.getObject("ride_started_at", OffsetDateTime.class)))
                .list();
    }

    @Override
    public int invalidateIfValid(
            String rentRequestId, String rentalId, OffsetDateTime rideStartedAt, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE pass_usage
                SET status = 'INVALID', rental_id = :rentalId, ride_started_at = :rideStartedAt, is_confirm_held = false,
                    closed_at = :closedAt
                WHERE rent_request_id = :rentRequestId AND status <> 'INVALID'
                """)
                .param("rentRequestId", rentRequestId)
                .param("rentalId", rentalId)
                .param("rideStartedAt", rideStartedAt)
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public Optional<String> invalidateRideIfValid(String rentalId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE pass_usage SET status = 'INVALID', is_confirm_held = false, closed_at = :closedAt
                WHERE rental_id = :rentalId AND status <> 'INVALID'
                RETURNING pass_id
                """)
                .param("rentalId", rentalId)
                .param("closedAt", closedAt)
                .query(String.class)
                .optional();
    }

    @Override
    public Map<String, Integer> countStaleByTenant(OffsetDateTime markedBefore) {
        Map<String, Integer> counts = new TreeMap<>();
        jdbc.sql("""
                SELECT tenant_id, count(*) AS count FROM pass_usage
                WHERE status = 'MARKED' AND marked_at < :markedBefore AND NOT is_confirm_held
                GROUP BY tenant_id
                """).param("markedBefore", markedBefore).query((RowCallbackHandler)
                rs -> counts.put(rs.getString("tenant_id"), rs.getInt("count")));
        return counts;
    }
}
