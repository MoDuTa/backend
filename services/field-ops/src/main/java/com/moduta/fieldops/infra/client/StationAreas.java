package com.moduta.fieldops.infra.client;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_AREA_UNAVAILABLE;
import static com.moduta.fieldops.infra.client.SourcePage.text;

import com.moduta.common.core.error.BusinessException;
import com.moduta.fieldops.application.port.AreaSource;
import com.moduta.fieldops.domain.area.AreaTable;
import java.util.ArrayList;
import java.util.HashSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-FOP-01 API-STN-18. 첫 페이지부터 조회하고, 중간에 실패하면 부분 결과를 전부 버린다. */
@Component
@RequiredArgsConstructor
public class StationAreas implements AreaSource {
    private final StationHttpClient station;

    @Override
    public AreaTable read() {
        try {
            var rows = new ArrayList<AreaTable.Row>();
            var seen = new HashSet<String>();
            String cursor = null;
            do {
                var page = SourcePage.read(station.areas(cursor), seen);
                if (page.data().isEmpty() || page.data().size() > 5000)
                    throw new BusinessException(FOP_AREA_UNAVAILABLE);
                for (var item : page.data()) {
                    var active = item.path("isActive");
                    if (!active.isBoolean()) throw new BusinessException(FOP_AREA_UNAVAILABLE);
                    rows.add(new AreaTable.Row(
                            text(item, "districtCode"),
                            text(item, "districtName"),
                            text(item, "adminDongCode"),
                            text(item, "adminDongName"),
                            active.asBoolean()));
                }
                cursor = page.next();
            } while (cursor != null);
            return new AreaTable(rows);
        } catch (RuntimeException e) {
            throw new BusinessException(FOP_AREA_UNAVAILABLE);
        }
    }
}
