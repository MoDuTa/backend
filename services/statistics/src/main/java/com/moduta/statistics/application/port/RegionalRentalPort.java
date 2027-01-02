package com.moduta.statistics.application.port;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** F-STT-04 지역 rental 내부 API(API-RNT-40·41·42) 조회 포트. */
public interface RegionalRentalPort {

    FetchResult<DailyRentalCountsPage> fetchDailyRentalCounts(String tenantId, LocalDate from, LocalDate to);

    FetchResult<DailyRentalsPage> fetchDailyRentals(
            String tenantId, String usage, LocalDate date, @Nullable String cursor, int size);

    FetchResult<UnusedFixesPage> fetchUnusedFixes(String tenantId, LocalDate date, @Nullable String cursor, int size);

    enum FetchStatus {
        OK,
        /** 연결 실패·타임아웃·503 등 실제 무응답. */
        UNAVAILABLE,
        /** 4xx·기타 5xx·응답 형식 오류 등 해당 호출 실패. */
        FAILED
    }

    record FetchResult<T>(FetchStatus status, @Nullable T body) {
        public static <T> FetchResult<T> ok(T body) {
            return new FetchResult<>(FetchStatus.OK, body);
        }

        public static <T> FetchResult<T> unavailable() {
            return new FetchResult<>(FetchStatus.UNAVAILABLE, null);
        }

        public static <T> FetchResult<T> failed() {
            return new FetchResult<>(FetchStatus.FAILED, null);
        }

        public boolean isOk() {
            return status == FetchStatus.OK && body != null;
        }

        public boolean isUnavailable() {
            return status == FetchStatus.UNAVAILABLE;
        }
    }

    record DailyRentalCountsPage(
            String tenantId,
            Map<LocalDate, Integer> endedCounts,
            boolean reconClosed,
            @Nullable LocalDate reconClosedDate) {}

    record DailyRentalItem(
            String rentalId, @Nullable String userId, Instant startedAt, boolean noCharge, boolean correction) {}

    record DailyRentalsPage(
            String tenantId,
            int totalCount,
            boolean reconClosed,
            @Nullable LocalDate reconClosedDate,
            List<DailyRentalItem> items,
            @Nullable String nextCursor) {}

    record UnusedFixItem(String rentalId, LocalDate originalStartDate) {}

    record UnusedFixesPage(
            String tenantId,
            int totalCount,
            boolean reconClosed,
            @Nullable LocalDate reconClosedDate,
            List<UnusedFixItem> items,
            @Nullable String nextCursor) {}
}
