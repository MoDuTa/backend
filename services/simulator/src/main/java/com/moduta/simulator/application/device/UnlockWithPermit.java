package com.moduta.simulator.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.device.DeviceEventLog.Draft;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult.Outcome;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.DeviceEventType;
import com.moduta.simulator.domain.device.DeviceSecretCipher;
import com.moduta.simulator.domain.device.DeviceSecretCipher.SecretType;
import com.moduta.simulator.domain.device.DeviceSession;
import com.moduta.simulator.domain.device.DeviceSessionRepository;
import com.moduta.simulator.domain.device.HpkeBox;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.UnlockAttempt;
import com.moduta.simulator.domain.device.UnlockAttemptRepository;
import com.moduta.simulator.domain.device.UnlockResult;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-SIM-08 허가값으로 잠금 풀기. 난수 하나로 한 번만 연다.
 *
 * <p>세션 키를 먼저 풀고, 해제 실행 기록·사건 두 건·새 세션·열림을 한 트랜잭션으로 저장한다. 열지 않으면 이전 세션과 미전송 사건이 그대로 남는다(D-SIM-40).
 */
@Service
@RequiredArgsConstructor
public class UnlockWithPermit {

    private final CandidateLocker candidates;
    private final PermitReader permits;
    private final UnlockAttemptRepository attempts;
    private final DeviceSessionRepository sessions;
    private final VirtualDeviceRepository devices;
    private final DeviceEventLog eventLog;
    private final DeviceSecretCipher cipher;
    private final DeviceSigner signer;
    private final DatabaseTime databaseTime;

    @Transactional
    public UnlockWithPermitResult execute(String candidateId, SignedValue permitValue) {
        LockedCandidate candidate = candidates.lock(candidateId);
        if (candidate == null || candidate.isFake()) {
            return result(Outcome.NO_RESPONSE);
        }
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        VirtualDevice device = candidate.device();
        Permit permit = permits.readPermit(device, permitValue);
        if (permit == null) {
            return result(Outcome.REJECTED);
        }
        UnlockAttempt attempt = attempts.find(device.getDeviceId(), permit.getRequestId());
        if (attempt == null || !attempt.hasIssued(permit.getPurpose(), permit.getDeviceNonce())) {
            // 이미 쓴 난수도 여기에 든다. 미실행이라고 증명하지 않는다(E2, E6)
            return result(Outcome.REJECTED);
        }
        if (attempt.isExpiredAt(now)) {
            byte[] proof = DeviceMessages.bytes(
                    DeviceMessages.notExecutedProof(device, permit, permitValue.encodedSignature(), now));
            return UnlockWithPermitResult.builder()
                    .result(Outcome.NOT_EXECUTED)
                    .notExecutedProof(signer.sign(device, proof))
                    .build();
        }
        byte[] sessionKey = openSessionKey(device, permit, attempt);
        if (sessionKey == null) {
            return result(Outcome.REJECTED);
        }
        if (candidate.has(AnomalyType.UNLOCK_BLOCKED)) {
            return result(Outcome.NO_RESPONSE);
        }
        return unlock(candidate, permit, sessionKey, now);
    }

    private UnlockWithPermitResult unlock(
            LockedCandidate candidate, Permit permit, byte[] sessionKey, OffsetDateTime now) {
        String deviceId = candidate.device().getDeviceId();
        UnlockResult unlockResult = candidate.has(AnomalyType.UNLOCK_SENSOR_ERROR)
                ? UnlockResult.SENSOR_ERROR
                : UnlockResult.OPEN_CONFIRMED;
        List<DeviceEvent> events = eventLog.sign(
                candidate,
                now,
                new Draft(
                        DeviceEventType.UNLOCK_EXEC,
                        permit.getRentalId(),
                        permit.getRequestId(),
                        DeviceMessages.unlockExecContent(permit.getPurpose(), permit.getEncodedNonce())),
                new Draft(
                        DeviceEventType.UNLOCK_RESULT,
                        permit.getRentalId(),
                        permit.getRequestId(),
                        DeviceMessages.unlockResultContent(
                                permit.getPurpose(), unlockResult, permit.getEncodedNonce())));
        int executed = attempts.executeIfIssued(
                deviceId,
                permit.getRequestId(),
                permit.getDeviceNonce(),
                permit.getRentalId(),
                events.getFirst().getEventSeq(),
                unlockResult,
                events.getLast().getEventSeq(),
                now);
        if (executed == 0) {
            return result(Outcome.REJECTED);
        }
        // 새 사건을 붙이기 전에 반영한다. 허가값의 확인 순번이 방금 만든 사건까지 지우지 못한다
        eventLog.acknowledge(deviceId, candidate.device().getTenantId(), permit.getAckSeq());
        eventLog.append(events, now);
        sessions.replace(session(candidate.device(), permit, sessionKey, now));
        devices.open(deviceId);
        return UnlockWithPermitResult.builder()
                .result(Outcome.OK)
                .unlockResult(events.getLast().getSigned())
                .build();
    }

    private byte @Nullable [] openSessionKey(VirtualDevice device, Permit permit, UnlockAttempt attempt) {
        byte[] ephemeralPrivateKey = cipher.decrypt(
                device.getEncKeyId(),
                SecretType.EPHEMERAL_PRIVATE_KEY,
                device.getDeviceId(),
                Objects.requireNonNull(attempt.getEphemeralPrivateKeyEnc()));
        return HpkeBox.openSessionKey(
                ephemeralPrivateKey,
                device.getBikeNo(),
                permit.getRequestId(),
                permit.getEncodedNonce(),
                permit.getSessionKeyEnc());
    }

    /** 단말이 허가값을 받은 시각부터 유효 시간을 센다. */
    private DeviceSession session(VirtualDevice device, Permit permit, byte[] sessionKey, OffsetDateTime now) {
        return DeviceSession.builder()
                .deviceId(device.getDeviceId())
                .rentalId(permit.getRentalId())
                .requestId(permit.getRequestId())
                .sessionKeyEnc(
                        cipher.encrypt(device.getEncKeyId(), SecretType.SESSION_KEY, device.getDeviceId(), sessionKey))
                .validSeconds(permit.getSessionValidSeconds())
                .receivedAt(now)
                .expiresAt(now.plusSeconds(permit.getSessionValidSeconds()))
                .build();
    }

    private static UnlockWithPermitResult result(Outcome outcome) {
        return UnlockWithPermitResult.builder().result(outcome).build();
    }
}
