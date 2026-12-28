package com.moduta.simulator.application.device;

import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.device.dto.CandidateResult;
import com.moduta.simulator.application.device.dto.HandleSessionRequestCommand;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.ReplaceServerKeysCommand;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.domain.device.DeviceSamples;
import com.moduta.simulator.domain.device.SessionProof;
import com.moduta.simulator.domain.device.SessionRequestType;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** 시민 앱이 rental에서 받은 값을 가상 단말에 전하는 순서를 대신한다. */
public record AppFixture(
        DeviceFixture devices,
        ReplaceServerKeys serverKeys,
        FindCandidates find,
        RespondToPermitToken respond,
        UnlockWithPermit unlock,
        HandleSessionRequest handle) {

    public static final String BIKE = "001-000123";
    public static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    public static final String NEXT_RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    public static final String TEMP_UNLOCK_REQUEST = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632030";

    /** {@link #BIKE}에 연결된 가상 단말 하나와 001 지자체의 서버 공개키를 만든다. */
    public String createDevice() {
        registerServerKeys();
        return devices.linked(BIKE);
    }

    public void registerServerKeys() {
        serverKeys.execute(ReplaceServerKeysCommand.builder()
                .operatorId(DeviceTestConfig.ROOT)
                .tenantId("001")
                .signKeys(Map.of(
                        TestRental.SIGN_KEY_ID,
                        Base64.getEncoder().encodeToString(DeviceSamples.key("server", "publicKey"))))
                .sealPublicKey(Base64.getEncoder().encodeToString(DeviceSamples.key("seal", "publicKey")))
                .build());
    }

    /** 진짜 후보의 번호. 늘 마지막에 온다. */
    public String candidate() {
        return find.execute(BIKE).getLast().getCandidateId();
    }

    /** 가짜 후보 재현이 켜져 있을 때 앞에 오는 후보의 번호 */
    public String fakeCandidate() {
        List<CandidateResult> candidates = find.execute(BIKE);
        if (candidates.size() != 2) {
            throw new IllegalStateException("가짜 후보가 없습니다");
        }
        return candidates.getFirst().getCandidateId();
    }

    public RespondToPermitTokenResult sendToken(String purpose, String requestId, int issueNo) {
        return respond.execute(candidate(), TestRental.token(purpose, BIKE, requestId, issueNo));
    }

    /** 대여 요청의 단말 응답을 받는다. 요청 번호는 대여 번호와 같다. */
    public SignedValue respondToRent(String rentalId) {
        return sendToken("RENT", rentalId, 1).getDeviceResponse();
    }

    public UnlockWithPermitResult sendPermit(SignedValue permit) {
        return unlock.execute(candidate(), permit);
    }

    /** 대여해서 잠금을 연다. 세션 키는 {@link TestRental#SESSION_KEY}다. */
    public UnlockWithPermitResult rent(String rentalId) {
        return sendPermit(TestRental.permit(respondToRent(rentalId), rentalId, 0));
    }

    public HandleSessionRequestResult request(SessionRequestType type, String rentalId, SessionProof proof) {
        return handle.execute(command(candidate(), type, rentalId, proof));
    }

    public static HandleSessionRequestCommand command(
            String candidateId, SessionRequestType type, String rentalId, SessionProof proof) {
        return HandleSessionRequestCommand.builder()
                .candidateId(candidateId)
                .requestType(type)
                .rentalId(rentalId)
                .proof(proof)
                .build();
    }

    /** 앱이 만드는 요청 증명(API-SIM-15). 구현의 계산과 따로 만든다. */
    public static SessionProof proof(byte[] sessionKey, SessionRequestType type, String rentalId, int nonceByte) {
        byte[] nonce = new byte[16];
        Arrays.fill(nonce, (byte) nonceByte);
        byte[] head = ("MODUTA-SESSION-V1\n" + type.name() + "\n" + rentalId + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(sessionKey, "HmacSHA256"));
            byte[] tag = mac.doFinal(ByteBuffer.allocate(head.length + nonce.length)
                    .put(head)
                    .put(nonce)
                    .array());
            return SessionProof.decode(Base64.getEncoder()
                    .encodeToString(ByteBuffer.allocate(48).put(nonce).put(tag).array()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public byte[] publicKey(String deviceId) {
        return (byte[]) devices.device(deviceId).get("public_key");
    }

    public Map<String, Object> attempt(String requestId) {
        return devices.jdbc()
                .sql("SELECT * FROM unlock_attempt WHERE request_id = ?")
                .param(requestId)
                .query()
                .singleRow();
    }

    public Map<String, Object> session(String deviceId) {
        return devices.jdbc()
                .sql("SELECT * FROM device_session WHERE device_id = ?")
                .param(deviceId)
                .query()
                .singleRow();
    }

    /** 미전송 사건의 순번. 작은 것부터다. */
    public List<Long> pendingSeqs() {
        return devices.jdbc()
                .sql("SELECT event_seq FROM pending_event ORDER BY event_seq")
                .query(Long.class)
                .list();
    }

    /** 순번이 {@code count}까지 붙은 단말의 미전송 사건을 이전 대여의 잠금 결과로 채운다. */
    public void fillPending(String deviceId, String rentalId, int count) {
        devices.jdbc()
                .sql("""
                INSERT INTO pending_event
                    (device_id, event_seq, tenant_id, event_type, rental_id, boot_no, elapsed_ms, signed_body, signature,
                     occurred_at)
                SELECT :id, n, (SELECT tenant_id FROM virtual_device WHERE device_id = :id), 'LOCK_RESULT', :rentalId, 1, 0,
                       convert_to('{"eventSeq":' || n || ',"rentalId":"' || :rentalId || '"}', 'UTF8'), :signature, now()
                FROM generate_series(1, :count) AS n
                """)
                .param("id", deviceId)
                .param("rentalId", rentalId)
                .param("signature", new byte[64])
                .param("count", count)
                .update();
        devices.jdbc().sql("""
                UPDATE virtual_device SET last_event_seq = :count, next_event_send_at = booted_at WHERE device_id = :id
                """).param("count", count).param("id", deviceId).update();
    }

    /** 미전송 사건의 원문. 순번이 작은 것부터다. */
    public List<SignedValue> pendingEvents() {
        return devices.jdbc()
                .sql("SELECT signed_body, signature FROM pending_event ORDER BY device_id, event_seq")
                .query((rs, row) -> SignedValue.decode(
                        Base64.getEncoder().encodeToString(rs.getBytes("signed_body")),
                        Base64.getEncoder().encodeToString(rs.getBytes("signature"))))
                .list();
    }

    /** 마지막 잠금 결과(F-SIM-03)를 대신 남긴다. 확인용 키는 지금 세션의 것이다. */
    public void recordLockResult(String deviceId, SignedValue lockResult) {
        devices.jdbc()
                .sql("""
                INSERT INTO lock_result
                    (device_id, event_seq, locked_at, is_fully_locked, rental_id, signed_body, signature, verify_key_enc)
                SELECT device_id, 9, now(), true, rental_id, :body, :signature, session_key_enc
                FROM device_session WHERE device_id = :id
                """)
                .param("id", deviceId)
                .param("body", lockResult.getPayload())
                .param("signature", lockResult.getSignature())
                .update();
        lock(deviceId);
    }

    /** 같은 지자체 비콘을 인식해 세션을 버린 잠금 */
    public void lockWithSession(String deviceId, SignedValue lockResult) {
        recordLockResult(deviceId, lockResult);
        devices.jdbc()
                .sql("DELETE FROM device_session WHERE device_id = ?")
                .param(deviceId)
                .update();
    }

    /** 재부팅(F-SIM-04 A1)으로 실행하지 않은 난수를 버린 것을 대신한다. */
    public void discardNonce() {
        devices.jdbc().sql("""
                UPDATE unlock_attempt SET status = 'DISCARDED', nonce = NULL, ephemeral_private_key_enc = NULL
                WHERE status = 'ISSUED'
                """).update();
    }

    /** 잠그기(F-SIM-03)를 대신한다. 세션은 그대로 둔다. */
    public void lock(String deviceId) {
        devices.jdbc()
                .sql("UPDATE virtual_device SET lock_state = 'LOCKED' WHERE device_id = ?")
                .param(deviceId)
                .update();
    }
}
