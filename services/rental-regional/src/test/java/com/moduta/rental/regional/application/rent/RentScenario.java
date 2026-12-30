package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyPolicyChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.ApplyTenantStatus;
import com.moduta.rental.regional.application.copy.CopyTestConfig;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.application.rent.dto.ApproveRentCommand;
import com.moduta.rental.regional.application.rent.dto.ApproveRentResult;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand;
import com.moduta.rental.regional.domain.copy.PolicyChange;
import com.moduta.rental.regional.domain.permit.DeviceCrypto.Ephemeral;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.PassEligibility;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotState;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 대여 시험이 함께 쓰는 단계. 09:00에 대여소에 대기 자전거가 한 대 있고 다른 서비스는 모두 허락한다. */
@RequiredArgsConstructor
public class RentScenario {

    public static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    public static final String OTHER_USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632041";
    public static final long BOOT = 3;

    private static final long HOUR = 3_600_000;

    private final ApplyBikeChange applyBikeChange;
    private final ApplyStationChange applyStationChange;
    private final ApplyPolicyChange applyPolicyChange;
    private final ApplyTenantStatus applyTenantStatus;
    private final IssueRentTicket issueRentTicket;
    private final ApproveRent approveRent;
    private final DecideRentRequest decideRentRequest;
    private final CentralSlotPort slots;
    private final PassPort passes;
    private final MovableClock clock;
    private final CopyFixture fixture;

    /** 대여할 수 있는 자전거와 그 단말 */
    public TestDevice prepare() {
        TestDevice device = TestDevice.on(BIKE);
        applyBikeChange.execute(device.asset(1));
        applyStationChange.execute(CopyTestConfig.station(STATION, 1, "OPERATING"), false);
        fixture.placeIdle(BIKE, STATION);
        fixture.jdbc()
                .sql("UPDATE bike_usage SET state_changed_at = ?")
                .param(START.minusDays(1))
                .update();
        fixture.setStock(STATION, 1, 1);
        applyPolicyChange.execute(
                PolicyChange.deliver(CopyTestConfig.policy("P1", 1, "2026-12-01T00:00:00+09:00", 200)));
        applyTenantStatus.execute(CopyTestConfig.tenantEvent("APPLY", 3, 3, "ACTIVE", null));
        // 준비하면서 보낸 이벤트는 시험에서 세지 않는다
        fixture.jdbc().sql("DELETE FROM outbox_event").update();
        when(slots.getSlot(any())).thenReturn(new SlotState(false, null, null));
        when(slots.occupy(any(), any())).thenReturn(SlotAnswer.TAKEN);
        when(slots.reoccupy(any(), any(), anyInt())).thenReturn(SlotAnswer.TAKEN);
        when(passes.getEligibility(any()))
                .thenReturn(new PassEligibility(null, new PassEligibility.Pass("PASS-1", 60)));
        when(passes.mark(any(), any())).thenReturn(Optional.empty());
        when(passes.findMarked(any())).thenReturn(Optional.empty());
        return device;
    }

    /** 사전 조회를 통과해 받은 대여 요청 번호 */
    public String issueTicket(String userId) {
        return Objects.requireNonNull(issueRentTicket.execute(userId, BIKE).getRentRequestId());
    }

    /** 첫 승인까지 마쳐 허가값을 받은 대여 요청 번호. 단말 난수는 {@code nonce(1)}이다. */
    public String approve(TestDevice device, String userId) {
        String id = issueTicket(userId);
        approve(userId, id, response(device, id, 1, nonce(1)));
        return id;
    }

    public ApproveRentResult approve(String userId, String id, SignedText response) {
        return approve(userId, id, response, null);
    }

    public ApproveRentResult approve(String userId, String id, SignedText response, @Nullable SignedText sealed) {
        return approveRent.execute(ApproveRentCommand.builder()
                .userId(userId)
                .rentRequestId(id)
                .deviceResponse(response)
                .sealedRecords(sealed)
                .build());
    }

    /** 지금 단말이 토큰에 답한 응답 */
    public SignedText response(TestDevice device, String id, int issueNo, String nonce) {
        return response(device, id, issueNo, nonce, body -> {});
    }

    public SignedText response(
            TestDevice device, String id, int issueNo, String nonce, Consumer<Map<String, Object>> change) {
        Map<String, Object> body =
                device.responseBody(id, issueNo, nonce, Ephemeral.create().publicKey(), BOOT, elapsed());
        change.accept(body);
        return device.signText(body);
    }

    /** 이미 해제를 실행한 단말의 응답. 난수와 임시 공개키가 없다. */
    public SignedText executedResponse(
            TestDevice device, String id, String lockState, List<Map<String, Object>> recentEvents) {
        return response(device, id, 1, nonce(1), body -> {
            body.put("deviceNonce", null);
            body.put("ephemeralPublicKey", null);
            body.put("lockState", lockState);
            body.put("recentEvents", recentEvents);
        });
    }

    /** 시험 시계에 맞춘 단말의 경과 시간. 09:00에 켠 지 한 시간이다. */
    public long elapsed() {
        return HOUR + Duration.between(START.toInstant(), clock.instant()).toMillis();
    }

    /** 서로 다른 16바이트 단말 난수 */
    public static String nonce(int seed) {
        byte[] bytes = new byte[16];
        Arrays.fill(bytes, (byte) seed);
        return Base64.getEncoder().encodeToString(bytes);
    }

    /** {@code nonce}로 받은 허가값의 해제가 열렸다는 사건 */
    public TestEvent opened(long eventSeq, String id, String nonce) {
        return TestEvent.of(eventSeq, "UNLOCK_RESULT", id, id, BOOT, elapsed()).withContent("deviceNonce", nonce);
    }

    /** 그 대여의 잠금 사건 */
    public TestEvent locked(long eventSeq, String id) {
        return TestEvent.of(eventSeq, "LOCK_RESULT", id, null, BOOT, elapsed());
    }

    /** 관리자가 실패로 정해 자전거를 대기로 되돌린 상태 */
    public void failByAdmin(String id) {
        escalate(id);
        decideRentRequest.execute(DecideRentRequestCommand.builder()
                .rentRequestId(id)
                .decision(DecideRentRequestCommand.Decision.FAIL)
                .memo("잠겨 있음")
                .adminId("ADMIN-1")
                .isCentralMaster(false)
                .build());
    }

    public Map<String, Object> request(String id) {
        return fixture.row("SELECT * FROM rent_request WHERE rent_request_id = '%s'".formatted(id));
    }

    /** 이용자 신고로 자리를 비운 상태(F-RNT-05) */
    public void releaseByReport(String id) {
        fixture.jdbc()
                .sql("UPDATE rent_request SET is_released_by_report = true, slot_seq = 1 WHERE rent_request_id = ?")
                .param(id)
                .update();
    }

    /** 관리자에게 이관한 상태(F-RNT-19) */
    public void escalate(String id) {
        fixture.jdbc()
                .sql("UPDATE rent_request SET escalated_at = ? WHERE rent_request_id = ?")
                .param(START.plusMinutes(10))
                .param(id)
                .update();
    }
}
