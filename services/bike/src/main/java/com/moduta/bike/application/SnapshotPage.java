package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;

/** F-BIK-08 사본 조회 오류와 빈 결과를 구분한다. */
final class SnapshotPage {
    private SnapshotPage() {}

    static <T> PageResponse<T> all(List<T> rows) {
        return PageResponse.of(rows, null, rows.size());
    }

    static <T> T read(Supplier<T> query) {
        try {
            return query.get();
        } catch (DataAccessException ex) {
            throw new BusinessException(BIK_SNAPSHOT_UNAVAILABLE);
        }
    }
}
