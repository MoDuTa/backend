package com.moduta.bike.application.port;

import java.time.OffsetDateTime;

/** F-BIK-01·03 자전거 최초 등록과 유효한 단말 변경 사본 발행. */
public interface BikeAssetEvents {
    void registered(String tenantId, String bikeNo);

    void imported(String bikeNo, OffsetDateTime now);

    void changed(String bikeNo, OffsetDateTime now);
}
