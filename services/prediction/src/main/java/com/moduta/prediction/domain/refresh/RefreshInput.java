package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 한 회차의 세 요청이 함께 쓰는 갱신 입력.
 *
 * @param snapshotAt 재고와 이용 건수를 센 끝(제외)
 * @param madeAt 입력을 만든 시각. AI가 추적용으로만 남긴다
 * @param opsReceivedAt 운행 현황을 받은 시각. 받지 못했으면 null
 * @param centers {@code stations}의 담당 센터 전부
 * @param requestType 트럭 요청의 종류
 * @param isUsageLagged 이용 이벤트가 밀려 건수를 모두 비웠는지
 */
public record RefreshInput(
        OffsetDateTime baseAt,
        OffsetDateTime snapshotAt,
        OffsetDateTime madeAt,
        @Nullable OffsetDateTime opsReceivedAt,
        List<StationInput> stations,
        List<CenterInput> centers,
        RequestType requestType,
        boolean isUsageLagged) {}
