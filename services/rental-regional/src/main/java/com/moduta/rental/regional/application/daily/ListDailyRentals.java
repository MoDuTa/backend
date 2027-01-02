package com.moduta.rental.regional.application.daily;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.regional.application.daily.dto.ListDailyRentalsResult;
import com.moduta.rental.regional.domain.rental.DailyRental;
import com.moduta.rental.regional.domain.rental.DailyRentalRepository;
import com.moduta.rental.regional.domain.rental.DailyUsage;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-RNT-32 날짜별 대여 집계 조회(다시 집계, 적립 대조, 정정 재전송 대조) */
@Service
@RequiredArgsConstructor
public class ListDailyRentals {

    private final DailySnapshotReader snapshot;
    private final DailyRentalRepository rentals;
    private final DeploymentNames names;
    private final CursorCodec cursors;

    public ListDailyRentalsResult execute(DailyUsage usage, LocalDate date, @Nullable String cursor, int size) {
        Object[] conditions = {"API-RNT-41", usage, date};
        String after = cursors.decode(cursor, String.class, conditions);
        return snapshot.read(() -> {
            PageSlice<DailyRental, String> page =
                    PageSlice.of(rentals.find(usage, date, after, size + 1), size, DailyRental::getRentalId);
            return ListDailyRentalsResult.builder()
                    .tenantId(names.tenantId().orElseThrow().value())
                    .totalCount(rentals.count(usage, date))
                    .items(page.items())
                    .reconClosedDate(snapshot.reconClosedDate())
                    .nextCursor(cursors.encode(page.nextKey(), conditions))
                    .size(page.size())
                    .build();
        });
    }
}
