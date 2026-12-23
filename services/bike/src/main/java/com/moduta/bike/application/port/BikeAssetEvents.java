package com.moduta.bike.application.port;

/** F-BIK-01 신규 자전거의 최초 사본 발행. */
public interface BikeAssetEvents {
    void registered(String tenantId, String bikeNo);
}
