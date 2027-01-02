package com.moduta.prediction.domain.export;

import java.time.LocalDate;

/** AI팀에 내보내는 자료의 종류(ERD 3.21) */
public enum ExportType {
    /** 대여소 기준정보 파일 */
    STATION_MASTER("stations"),
    /** 예측 오차 자료 */
    FORECAST_ERROR("forecast-errors");

    private final String folder;

    ExportType(String folder) {
        this.folder = folder;
    }

    /** 지자체 번호와 날짜로 고정한 파일 이름. 다시 올리면 덮어쓴다(API 명세서 3.4). */
    public String objectKey(String tenantId, LocalDate targetDate) {
        return folder + "/" + tenantId + "/" + targetDate + ".csv";
    }
}
