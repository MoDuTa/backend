package com.moduta.prediction.application.port;

import com.moduta.prediction.domain.ops.OpsCenterReport;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 센터별 운행 현황의 원본인 같은 지역 field-ops(FieldOps F-FOP-13). */
public interface FieldOpsPort {

    /** 모든 센터의 현황. 값은 확인하지 않은 채로 돌려준다. */
    List<@Nullable OpsCenterReport> getCenters();
}
