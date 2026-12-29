package com.moduta.bike.application.port;

import tools.jackson.databind.JsonNode;

/** F-BIK-04 Rental 정비 완료 처리 요청. */
public interface CompleteRepair {
    record Body(String repairNo, long bikeVersion) {}

    JsonNode complete(String bikeNo, String key, Body body);
}
