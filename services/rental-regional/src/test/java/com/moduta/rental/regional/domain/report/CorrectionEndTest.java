package com.moduta.rental.regional.domain.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.report.CorrectionEnd.Basis;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 대여는 14:00에 시작했다. 시각은 모두 같은 날이다. */
class CorrectionEndTest {

    private static final RentalRecord RIDING =
            rental(RentalStatus.OVERDUE).usageStatus(UsageStatus.RIDING).build();
    private static final RentalRecord TEMP_LOCKED =
            rental(RentalStatus.OVERDUE).usageStatus(UsageStatus.TEMP_LOCKED).build();

    @Test
    @DisplayName("S3 반납 보정: 마지막 잠금 시각에 끝난다")
    void endsAtLastLock() {
        assertThat(CorrectionEnd.of(returnFail("15:25"), TEMP_LOCKED, lock(5, "14:20"), List.of(rentOpen("14:00"))))
                .contains(end(Basis.LAST_LOCK, "14:20"));
    }

    @Test
    @DisplayName("S3 예시: 잠근 뒤 임시잠금을 풀고 다시 탔는데 그 뒤의 잠금 기록이 없으면 신고 시각에 끝난다")
    void endsAtReportWhenUnlockedAfterLock() {
        List<UnlockRecord> unlocks = List.of(rentOpen("14:00"), tempOpen(7, "14:40"));

        assertThat(CorrectionEnd.of(returnFail("15:25"), RIDING, lock(5, "14:20"), unlocks))
                .contains(end(Basis.REPORTED_AT, "15:25"));
    }

    @Test
    @DisplayName("S3 반납 보정: 잠금 기록이 없으면 신고 시각에 끝난다")
    void endsAtReportWithoutLock() {
        assertThat(CorrectionEnd.of(returnFail("15:25"), RIDING, null, List.of(rentOpen("14:00"))))
                .contains(end(Basis.REPORTED_AT, "15:25"));
        assertThat(CorrectionEnd.of(returnFail("15:25"), RIDING, null, List.of()))
                .contains(end(Basis.REPORTED_AT, "15:25"));
    }

    @Test
    @DisplayName("F-RNT-07 E5 반납 확인 실패를 신고한 뒤에 풀고 지금 타고 있으면 현장 확인 시각이 필요하다")
    void needsSiteCheckWhenReopenedAfterReport() {
        List<UnlockRecord> unlocks = List.of(rentOpen("14:00"), tempOpen(7, "15:30"));

        assertThat(CorrectionEnd.of(returnFail("15:25"), RIDING, lock(5, "14:20"), unlocks))
                .contains(new CorrectionEnd(Basis.SITE_CHECK, null, at("15:30")));
        assertThat(CorrectionEnd.of(returnFail("15:25"), TEMP_LOCKED, lock(9, "15:40"), unlocks))
                .contains(end(Basis.LAST_LOCK, "15:40"));
    }

    @Test
    @DisplayName("R-RNT-06 마지막으로 풀린 시각을 계산할 수 없으면 앞선 사건의 늦은 쪽을 쓰고, 그것도 모르면 현장 확인 시각이 필요하다")
    void usesPreviousEventTime() {
        UnlockRecord knownBefore = new UnlockRecord(new EventOrder(2, 7), true, null, null, at("15:20"));
        UnlockRecord knownAfter = new UnlockRecord(new EventOrder(2, 7), true, null, null, at("15:26"));
        UnlockRecord unknown = new UnlockRecord(new EventOrder(2, 7), true, null, null, null);

        assertThat(CorrectionEnd.of(returnFail("15:25"), RIDING, null, List.of(knownBefore)))
                .contains(end(Basis.REPORTED_AT, "15:25"));
        assertThat(CorrectionEnd.of(returnFail("15:25"), RIDING, null, List.of(knownAfter)))
                .contains(new CorrectionEnd(Basis.SITE_CHECK, null, at("15:26")));
        assertThat(CorrectionEnd.of(returnFail("15:25"), RIDING, null, List.of(unknown)))
                .contains(new CorrectionEnd(Basis.SITE_CHECK, null, null));
    }

    @Test
    @DisplayName("F-RNT-07 E5 대여를 시작할 때 안 풀린다고 신고했는데 지금 타고 있으면 풀린 시각과 상관없이 현장 확인 시각이 필요하다")
    void needsSiteCheckForUnlockFail() {
        UserReport report = report(ReportType.UNLOCK_FAIL, TargetType.RENT_REQUEST, "14:05");

        assertThat(CorrectionEnd.of(report, RIDING, null, List.of(rentOpen("14:01"))))
                .contains(new CorrectionEnd(Basis.SITE_CHECK, null, at("14:01")));
        assertThat(CorrectionEnd.of(report, RIDING, null, List.of()))
                .contains(new CorrectionEnd(Basis.SITE_CHECK, null, null));
        assertThat(CorrectionEnd.of(report, TEMP_LOCKED, lock(5, "14:20"), List.of(rentOpen("14:01"))))
                .contains(end(Basis.LAST_LOCK, "14:20"));
    }

    @Test
    @DisplayName("S3 종료 후 점검: 임시잠금이 안 풀린다는 신고는 신고 시각에, 신고 뒤에 다시 잠갔으면 마지막 잠금 시각에 끝난다")
    void endsAtReportForTemporaryLock() {
        UserReport report = report(ReportType.UNLOCK_FAIL, TargetType.RENTAL, "14:30");

        assertThat(CorrectionEnd.of(report, TEMP_LOCKED, lock(5, "14:20"), List.of(rentOpen("14:00"))))
                .contains(end(Basis.REPORTED_AT, "14:30"));
        List<UnlockRecord> reopened = List.of(rentOpen("14:00"), tempOpen(7, "14:50"));
        assertThat(CorrectionEnd.of(report, TEMP_LOCKED, lock(8, "15:00"), reopened))
                .contains(end(Basis.LAST_LOCK, "15:00"));
    }

    @Test
    @DisplayName("F-RNT-07 E5 임시잠금 신고 뒤에 풀고 지금 타고 있으면 종료 후 점검이 거절되므로 반납 보정의 현장 확인 시각이 필요하다")
    void needsSiteCheckWhenTemporaryLockReopened() {
        UserReport report = report(ReportType.UNLOCK_FAIL, TargetType.RENTAL, "14:30");
        UnlockRecord unknownTime = new UnlockRecord(new EventOrder(2, 7), true, null, null, at("14:25"));

        assertThat(CorrectionEnd.of(report, RIDING, lock(5, "14:20"), List.of(tempOpen(7, "14:50"))))
                .contains(new CorrectionEnd(Basis.SITE_CHECK, null, at("14:50")));
        // 종료 후 점검은 풀린 시각을 계산할 수 없어도 거절한다
        assertThat(CorrectionEnd.of(report, RIDING, lock(5, "14:20"), List.of(unknownTime)))
                .contains(new CorrectionEnd(Basis.SITE_CHECK, null, at("14:25")));
    }

    @Test
    @DisplayName("F-RNT-07 E5 임시잠금을 푼 기록이 없거나 신고 전이면 다시 탄 것이 아니라서 신고 시각에 끝난다")
    void endsAtReportWhenNotReopened() {
        UserReport report = report(ReportType.UNLOCK_FAIL, TargetType.RENTAL, "14:30");
        UnlockRecord rentOpenWithoutTime = new UnlockRecord(new EventOrder(2, 1), false, null, null, null);

        assertThat(CorrectionEnd.of(report, RIDING, null, List.of(rentOpenWithoutTime)))
                .contains(end(Basis.REPORTED_AT, "14:30"));
        assertThat(CorrectionEnd.of(report, RIDING, lock(5, "14:10"), List.of(tempOpen(7, "14:20"))))
                .contains(end(Basis.REPORTED_AT, "14:30"));
    }

    @Test
    @DisplayName("F-RNT-07 A1-2 도난 전환된 대여는 계산한 시각이 전환 시각보다 앞일 때만 종료 시각이 바뀐다")
    void keepsTheftConvertedTime() {
        RentalRecord converted = rental(RentalStatus.ENDED)
                .endReason(EndReason.THEFT_CONVERTED)
                .endedAt(at("19:00"))
                .theftConvertedAt(at("19:00"))
                .build();

        assertThat(CorrectionEnd.of(returnFail("19:30"), converted, lock(5, "18:59"), List.of()))
                .contains(end(Basis.LAST_LOCK, "18:59"));
        assertThat(CorrectionEnd.of(returnFail("19:30"), converted, lock(5, "19:00"), List.of()))
                .contains(end(Basis.THEFT_CONVERTED_AT, "19:00"));
        assertThat(CorrectionEnd.of(returnFail("19:30"), converted, null, List.of()))
                .contains(end(Basis.THEFT_CONVERTED_AT, "19:00"));
    }

    @Test
    @DisplayName("F-RNT-07 A1-2·A3-3 잠금 해제 실패를 신고한 뒤 도난 전환된 대여도 계산한 시각이 전환 시각보다 앞일 때만 바뀐다")
    void keepsTheftConvertedTimeForUnlockFail() {
        RentalRecord converted = rental(RentalStatus.ENDED)
                .endReason(EndReason.THEFT_CONVERTED)
                .endedAt(at("19:00"))
                .theftConvertedAt(at("19:00"))
                .build();
        UserReport temporaryLock = report(ReportType.UNLOCK_FAIL, TargetType.RENTAL, "14:30");
        UserReport rentStart = report(ReportType.UNLOCK_FAIL, TargetType.RENT_REQUEST, "14:05");
        List<UnlockRecord> reopened = List.of(tempOpen(7, "14:50"));

        assertThat(CorrectionEnd.of(temporaryLock, converted, lock(5, "14:20"), List.of()))
                .contains(end(Basis.REPORTED_AT, "14:30"));
        // 지금 타고 있지 않으므로 신고 뒤에 풀렸어도 종료 후 점검이다
        assertThat(CorrectionEnd.of(temporaryLock, converted, lock(8, "15:00"), reopened))
                .contains(end(Basis.LAST_LOCK, "15:00"));
        assertThat(CorrectionEnd.of(temporaryLock, converted, lock(8, "19:10"), reopened))
                .contains(end(Basis.THEFT_CONVERTED_AT, "19:00"));
        assertThat(CorrectionEnd.of(rentStart, converted, null, List.of(rentOpen("14:01"))))
                .contains(end(Basis.REPORTED_AT, "14:05"));
        assertThat(CorrectionEnd.of(rentStart, converted, lock(5, "14:20"), List.of(rentOpen("14:01"))))
                .contains(end(Basis.LAST_LOCK, "14:20"));
    }

    @ParameterizedTest
    @EnumSource(value = EndReason.class, names = "THEFT_CONVERTED", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("F-RNT-07 E4 도난 전환이 아닌 사유로 끝난 대여는 보정할 수 없어 종료 시각이 없다")
    void isEmptyWhenEnded(EndReason endReason) {
        RentalRecord ended = rental(RentalStatus.ENDED)
                .endReason(endReason)
                .endedAt(at("15:00"))
                .build();

        assertThat(CorrectionEnd.of(returnFail("15:25"), ended, lock(5, "15:00"), List.of()))
                .isEmpty();
    }

    @Test
    @DisplayName("D-RNT-183 계산한 시각이 대여를 시작하기 전이면 시작 시각에 끝난다")
    void doesNotEndBeforeStart() {
        assertThat(CorrectionEnd.of(returnFail("15:25"), TEMP_LOCKED, lock(5, "13:59"), List.of()))
                .contains(end(Basis.LAST_LOCK, "14:00"));
    }

    @Test
    @DisplayName("D-RNT-175 단말이 바뀌었으면 순번이 작아도 새 단말의 사건을 뒤로 본다")
    void ordersNewDeviceLast() {
        LastLock lockOnNewDevice =
                new LastLock(new EventOrder(2, 3), at("14:50"), "TEMP_LOCKED", "NO_BEACON", null, null);
        UnlockRecord openOnOldDevice =
                new UnlockRecord(new EventOrder(0, 40), true, at("14:40"), at("14:40"), at("14:40"));

        assertThat(CorrectionEnd.of(returnFail("15:25"), TEMP_LOCKED, lockOnNewDevice, List.of(openOnOldDevice)))
                .contains(end(Basis.LAST_LOCK, "14:50"));
    }

    private static RentalRecord.RentalRecordBuilder rental(RentalStatus status) {
        return RentalRecord.builder()
                .rentalId("001-R1")
                .bikeNo("001-000001")
                .status(status)
                .startedAt(at("14:00"))
                .dueAt(at("15:00"))
                .rentStationId("001-S1");
    }

    private static UserReport returnFail(String reportedAt) {
        return report(ReportType.RETURN_FAIL, TargetType.RENTAL, reportedAt);
    }

    private static UserReport report(ReportType type, TargetType targetType, String reportedAt) {
        return new UserReport("001-P1", type, targetType, at(reportedAt), "RECEIVED", null, null);
    }

    private static LastLock lock(long eventSeq, String lockedAt) {
        return new LastLock(new EventOrder(2, eventSeq), at(lockedAt), "TEMP_LOCKED", "NO_BEACON", null, null);
    }

    private static UnlockRecord rentOpen(String time) {
        return new UnlockRecord(new EventOrder(2, 1), false, at(time), at(time), at(time));
    }

    private static UnlockRecord tempOpen(long eventSeq, String time) {
        return new UnlockRecord(new EventOrder(2, eventSeq), true, at(time), at(time), at(time));
    }

    private static CorrectionEnd end(Basis basis, String endedAt) {
        return new CorrectionEnd(basis, at(endedAt), null);
    }

    private static OffsetDateTime at(String time) {
        return OffsetDateTime.parse("2026-12-19T" + time + ":00+09:00");
    }
}
