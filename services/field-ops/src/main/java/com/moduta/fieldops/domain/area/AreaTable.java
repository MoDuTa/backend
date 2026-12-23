package com.moduta.fieldops.domain.area;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_AREA_UNAVAILABLE;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_REGION_CODE_INVALID;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_REGION_DUPLICATED;

import com.moduta.common.core.error.BusinessException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/** F-FOP-01 STN-18 한 번의 조회 범위에서만 사용하는 관할표. 동의 상위 구를 코드 앞자리로 추정하지 않는다. */
public final class AreaTable {
    public record Region(String regionLevel, String regionCode, String districtCode) {}

    public record Selection(
            @Nullable String regionLevel, @Nullable String regionCode) {}

    public record Row(
            String districtCode, String districtName, String adminDongCode, String adminDongName, boolean active) {}

    private final List<Row> rows;
    private final Map<String, String> districtByCode = new HashMap<>();

    public AreaTable(List<Row> input) {
        rows = List.copyOf(input);
        var names = new HashMap<String, String>();
        String previous = "";
        if (rows.isEmpty()) throw new BusinessException(FOP_AREA_UNAVAILABLE);
        for (Row row : rows) {
            String district = row.districtCode();
            String dong = row.adminDongCode();
            String key = district + dong;
            if (!district.matches("[0-9]{5}")
                    || !dong.matches("[0-9]{10}")
                    || !name(row.districtName())
                    || !name(row.adminDongName())
                    || key.compareTo(previous) <= 0) throw new BusinessException(FOP_AREA_UNAVAILABLE);
            previous = key;
            if (row.active()) {
                String known = names.putIfAbsent(district, row.districtName());
                if ((known != null && !known.equals(row.districtName()))
                        || districtByCode.putIfAbsent(dong, district) != null)
                    throw new BusinessException(FOP_AREA_UNAVAILABLE);
                districtByCode.put(district, district);
            }
        }
    }

    private static boolean name(String value) {
        return value.codePointCount(0, value.length()) <= 100
                && value.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL);
    }

    public List<Row> rows() {
        return rows;
    }

    public List<Region> validate(List<Selection> selections) {
        var regions = new TreeMap<String, Region>();
        var levels = new HashMap<String, String>();
        for (var selected : selections) {
            String code = selected.regionCode();
            String level = selected.regionLevel();
            if (code == null
                    || level == null
                    || !((level.equals("DISTRICT") && code.length() == 5)
                            || (level.equals("DONG") && code.length() == 10)))
                throw new BusinessException(FOP_REGION_CODE_INVALID);
            String district = districtByCode.get(code);
            if (district == null) throw new BusinessException(FOP_REGION_CODE_INVALID);
            String other = levels.putIfAbsent(district, level);
            if ((other != null && !level.equals(other))
                    || regions.putIfAbsent(code, new Region(level, code, district)) != null)
                throw new BusinessException(FOP_REGION_DUPLICATED);
        }
        return List.copyOf(regions.values());
    }
}
