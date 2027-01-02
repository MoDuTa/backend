package com.moduta.rental.regional.application.daily;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.regional.application.daily.dto.ListUnusedFixesResult;
import com.moduta.rental.regional.domain.rental.DailyRentalRepository;
import com.moduta.rental.regional.domain.rental.UnusedFix;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-RNT-32 날짜별 대여 집계 조회(미이용 정정 대조) */
@Service
@RequiredArgsConstructor
public class ListUnusedFixes {

    private final DailySnapshotReader snapshot;
    private final DailyRentalRepository rentals;
    private final DeploymentNames names;
    private final CursorCodec cursors;

    public ListUnusedFixesResult execute(LocalDate date, @Nullable String cursor, int size) {
        Object[] conditions = {"API-RNT-42", date};
        String after = cursors.decode(cursor, String.class, conditions);
        return snapshot.read(() -> {
            PageSlice<UnusedFix, String> page =
                    PageSlice.of(rentals.findUnusedFixes(date, after, size + 1), size, UnusedFix::rentalId);
            return ListUnusedFixesResult.builder()
                    .tenantId(names.tenantId().orElseThrow().value())
                    .totalCount(rentals.countUnusedFixes(date))
                    .items(page.items())
                    .reconClosedDate(snapshot.reconClosedDate())
                    .nextCursor(cursors.encode(page.nextKey(), conditions))
                    .size(page.size())
                    .build();
        });
    }
}
