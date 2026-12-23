package com.moduta.fieldops.application.admin;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.fieldops.application.admin.dto.AdminResult.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-02 소속·업무 상태별 기사 목록. */
@Service
@RequiredArgsConstructor
public class ListDrivers {
    private final JdbcClient jdbc;
    private final CursorCodec cursors;
    private final DeploymentNames names;

    @Transactional(readOnly = true)
    public PageSlice<Driver, String> execute(
            @Nullable String center, @Nullable Boolean working, @Nullable String cursor, int size) {
        if (size < 1 || size > 50 || "".equals(cursor)) throw new BusinessException(FOP_INVALID_INPUT);
        Object[] filter = {"API-FOP-05", names.tenantId().orElseThrow().value(), center, working, size};
        String after = cursors.decode(cursor, String.class, filter);
        if (cursor != null && (after == null || after.isBlank() || !cursor.equals(cursors.encode(after, filter))))
            throw new BusinessException(FOP_INVALID_INPUT);
        var rows = jdbc.sql("""
                select driver_id,driver_name,account_status,center_id,lock_status,
                active_session_id is not null as is_working,normal_load,broken_load,15-normal_load-broken_load as extra_capacity
                from driver where (:center::text is null or center_id=:center)
                and (:working::boolean is null or (active_session_id is not null)=:working)
                and (:last::text is null or driver_id>:last) order by driver_id limit :count
                """)
                .param("center", center)
                .param("working", working)
                .param("last", after)
                .param("count", size + 1)
                .query(Driver.class)
                .list();
        var page = PageSlice.of(rows, size, Driver::driverId);
        return new PageSlice<>(page.items(), cursors.encode(page.nextKey(), filter), size);
    }
}
