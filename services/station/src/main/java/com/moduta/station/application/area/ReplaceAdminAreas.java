package com.moduta.station.application.area;

import static com.moduta.station.domain.StationErrorCode.STN_INVALID_AREA;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.area.dto.ReplaceAdminAreasCommand;
import com.moduta.station.domain.area.AdminArea;
import com.moduta.station.domain.area.AdminAreaRepository;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-STN-11 사본 대조용 조회. D-STN-28 운영 담당이 승인한 지역별 관할표를 한 번에 교체한다. */
@Service
@RequiredArgsConstructor
public class ReplaceAdminAreas {
    private final DeploymentNames deployment;
    private final AdminAreaRepository areas;

    @Transactional
    public void execute(ReplaceAdminAreasCommand command) {
        if (!deployment.tenantId().orElseThrow().value().equals(command.getTenantId())
                || command.getExpectedCount() < 1
                || command.getRows().size() != command.getExpectedCount()) {
            throw new BusinessException(STN_INVALID_AREA);
        }
        List<AdminArea> rows = List.copyOf(command.getRows());
        var keys = new HashSet<String>();
        var districts = new HashMap<String, String>();
        var activeDongs = new HashSet<String>();
        for (AdminArea row : rows) {
            if (!isCode(row.districtCode(), 5)
                    || !isCode(row.adminDongCode(), 10)
                    || !isName(row.districtName())
                    || !isName(row.adminDongName())
                    || !keys.add(row.key())) {
                throw new BusinessException(STN_INVALID_AREA);
            }
            if (row.active()) {
                String existingName = districts.putIfAbsent(row.districtCode(), row.districtName());
                if ((existingName != null && !existingName.equals(row.districtName()))
                        || !activeDongs.add(row.adminDongCode())) {
                    throw new BusinessException(STN_INVALID_AREA);
                }
            }
        }
        areas.replace(rows);
    }

    private static boolean isName(@Nullable String name) {
        // 숫자와 가운뎃점을 함께 쓰는 행정동도 허용한다.
        return name != null
                && name.codePointCount(0, name.length()) <= 100
                && name.codePoints().anyMatch(ch -> Character.UnicodeScript.of(ch) == Character.UnicodeScript.HANGUL);
    }

    private static boolean isCode(@Nullable String code, int length) {
        return code != null && code.length() == length && code.matches("[0-9]+");
    }
}
