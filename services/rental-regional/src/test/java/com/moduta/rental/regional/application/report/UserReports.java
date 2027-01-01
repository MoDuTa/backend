package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;

import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.report.dto.ApplyReturnFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyReturnFailReportCommand.ApplyReturnFailReportCommandBuilder;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportCommand.ApplyTheftReportCommandBuilder;
import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand.ApplyUnlockFailReportCommandBuilder;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportCommand;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportCommand.ResolveUserReportCommandBuilder;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.report.Resolution;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** 이용자 신고 시험에서 함께 쓰는 요청과 조회 */
final class UserReports {

    private static final Position POSITION = new Position(new BigDecimal("37.5665"), new BigDecimal("126.978"));

    private UserReports() {}

    /** 대여를 시작할 때 풀리지 않는다는 신고 */
    static ApplyUnlockFailReportCommandBuilder unlockFail(
            String reportId, String rentRequestId, OffsetDateTime reportedAt) {
        return ApplyUnlockFailReportCommand.builder()
                .reportId(reportId)
                .reporterId(USER)
                .reportedAt(reportedAt)
                .targetType(TargetType.RENT_REQUEST)
                .rentRequestId(rentRequestId);
    }

    /** 임시잠금이 풀리지 않는다는 신고 */
    static ApplyUnlockFailReportCommandBuilder tempUnlockFail(
            String reportId, String rentalId, OffsetDateTime reportedAt) {
        return ApplyUnlockFailReportCommand.builder()
                .reportId(reportId)
                .reporterId(USER)
                .reportedAt(reportedAt)
                .targetType(TargetType.RENTAL)
                .rentalId(rentalId);
    }

    static ApplyReturnFailReportCommandBuilder returnFail(String reportId, String rentalId, OffsetDateTime reportedAt) {
        return ApplyReturnFailReportCommand.builder()
                .reportId(reportId)
                .reporterId(USER)
                .reportedAt(reportedAt)
                .rentalId(rentalId)
                .position(POSITION);
    }

    static ApplyTheftReportCommandBuilder theft(String reportId, String rentalId, OffsetDateTime reportedAt) {
        return ApplyTheftReportCommand.builder()
                .reportId(reportId)
                .rentalId(rentalId)
                .reporterId(USER)
                .reportedAt(reportedAt);
    }

    static ResolveUserReportCommandBuilder resolution(String decisionId, String reportId, Resolution resolution) {
        return ResolveUserReportCommand.builder()
                .decisionId(decisionId)
                .reportId(reportId)
                .resolution(resolution)
                .handlerId("ADMIN-1");
    }

    /** 지금 단말이 그 대여의 세션을 끝내며 서명한 세션 종료 증거 */
    static SignedText sessionEnd(RentScenario rents, TestDevice device, String rentalId, TestEvent... events) {
        return rents.response(device, rentalId, 1, nonce(1), body -> {
            body.put("purpose", "SESSION_END");
            body.keySet().removeAll(List.of("issueNo", "deviceNonce", "ephemeralPublicKey"));
            body.put(
                    "recentEvents",
                    List.of(events).stream().map(TestEvent::body).toList());
        });
    }

    static TestEvent sessionEnded(RentScenario rents, long eventSeq, String rentalId) {
        return TestEvent.of(eventSeq, "SESSION_END", rentalId, null, BOOT, rents.elapsed());
    }

    static Map<String, Object> row(CopyFixture fixture, String reportId) {
        return fixture.row("SELECT * FROM user_report WHERE report_id = '%s'".formatted(reportId));
    }

    static List<String> resultCodes(CopyFixture fixture) {
        return fixture.texts("SELECT request_id || ':' || result_code FROM external_request ORDER BY request_id");
    }
}
