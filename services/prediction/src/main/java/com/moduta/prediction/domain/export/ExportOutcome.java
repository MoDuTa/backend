package com.moduta.prediction.domain.export;

import org.jspecify.annotations.Nullable;

/**
 * 한 날짜의 자료를 만든 결과
 *
 * @param rowCount 머리줄을 뺀 줄 수. 올렸을 때만 있다
 * @param objectKey 올린 파일의 이름. 올렸을 때만 있다
 */
public record ExportOutcome(
        Status status, @Nullable Integer rowCount, @Nullable String objectKey) {

    /** 끝난 상태(ERD 3.21) */
    public enum Status {
        SUCCEEDED,
        /** 사본이 바뀌지 않아 만들지 않았다. 대여소 기준정보 파일에만 있다 */
        NO_CHANGE,
        FAILED
    }

    public static ExportOutcome uploaded(int rowCount, String objectKey) {
        return new ExportOutcome(Status.SUCCEEDED, rowCount, objectKey);
    }

    public static ExportOutcome noChange() {
        return new ExportOutcome(Status.NO_CHANGE, null, null);
    }

    public static ExportOutcome failed() {
        return new ExportOutcome(Status.FAILED, null, null);
    }
}
