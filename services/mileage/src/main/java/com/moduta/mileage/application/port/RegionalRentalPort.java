package com.moduta.mileage.application.port;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-MIL-12 지역 rental 내부 API(API-RNT-41 날짜별 대여 목록) 호출 포트. */
public interface RegionalRentalPort {

    /**
     * API-RNT-41 날짜별 대여 목록 조회.
     *
     * @param tenantId 대상 지자체 번호(X-Tenant-ID)
     * @param usage FIRST_END 또는 CORRECTED
     * @param date 조회 날짜(KST)
     * @param cursor 이전 페이지 nextCursor(첫 페이지는 null)
     * @param size 페이지 크기(1~1000)
     * @return 성공(OK), 실제 무응답·503(UNAVAILABLE), 그 밖의 오류·계약 위반(FAILED)
     */
    FetchResult fetchDailyRentals(String tenantId, String usage, LocalDate date, @Nullable String cursor, int size);

    enum FetchStatus {
        OK,
        UNAVAILABLE,
        FAILED
    }

    record FetchResult(FetchStatus status, @Nullable DailyRentalsPage page) {

        public static FetchResult ok(DailyRentalsPage page) {
            return new FetchResult(FetchStatus.OK, page);
        }

        public static FetchResult unavailable() {
            return new FetchResult(FetchStatus.UNAVAILABLE, null);
        }

        public static FetchResult failed() {
            return new FetchResult(FetchStatus.FAILED, null);
        }

        public boolean isOk() {
            return status == FetchStatus.OK && page != null;
        }

        public boolean isUnavailable() {
            return status == FetchStatus.UNAVAILABLE;
        }
    }

    record DailyRentalsPage(
            String tenantId,
            int totalCount,
            boolean reconClosed,
            @Nullable LocalDate reconClosedDate,
            List<DailyRentalItem> items,
            @Nullable String nextCursor,
            int size) {}

    record DailyRentalItem(
            String rentalId,
            String userId,
            Instant startedAt,
            String rentStationId,
            @Nullable Instant dueAt,
            Instant endedAt,
            @Nullable String returnStationId,
            String endReason,
            boolean lateReturn,
            boolean noCharge,
            boolean correction) {}
}
