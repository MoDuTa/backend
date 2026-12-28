package com.moduta.simulator.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.device.DeviceEventLog.Draft;
import com.moduta.simulator.application.device.dto.HandleSessionRequestCommand;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult.EvidenceKind;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult.Outcome;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.DeviceEventType;
import com.moduta.simulator.domain.device.DeviceSecretCipher;
import com.moduta.simulator.domain.device.DeviceSecretCipher.SecretType;
import com.moduta.simulator.domain.device.DeviceSession;
import com.moduta.simulator.domain.device.DeviceSessionRepository;
import com.moduta.simulator.domain.device.LockResult;
import com.moduta.simulator.domain.device.LockResultRepository;
import com.moduta.simulator.domain.device.LockState;
import com.moduta.simulator.domain.device.SessionRequest;
import com.moduta.simulator.domain.device.SessionRequestRepository;
import com.moduta.simulator.domain.device.SessionRequestType;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.UnlockResult;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-SIM-09 세션 키 요청 처리. 임시잠금 해제, 세션 종료(A1), 잠금 결과 받기(A2)다.
 *
 * <p>해제와 종료는 같은 요청 증명으로 한 번만 실행하고, 다시 오면 처음 준 증거를 그대로 준다(A3, D-SIM-27).
 */
@Service
@RequiredArgsConstructor
public class HandleSessionRequest {

    private final CandidateLocker candidates;
    private final SessionRequestRepository requests;
    private final DeviceSessionRepository sessions;
    private final LockResultRepository lockResults;
    private final VirtualDeviceRepository devices;
    private final DeviceEventLog eventLog;
    private final DeviceSecretCipher cipher;
    private final DeviceSigner signer;
    private final DatabaseTime databaseTime;

    @Transactional
    public HandleSessionRequestResult execute(HandleSessionRequestCommand command) {
        LockedCandidate candidate = candidates.lock(command.getCandidateId());
        if (candidate == null || candidate.isFake()) {
            return result(Outcome.NO_RESPONSE);
        }
        VirtualDevice device = candidate.device();
        // 세션보다 먼저 본다. 세션이 끝난 뒤에 다시 온 요청에도 처음 증거를 준다. 잠금 결과 받기는 기록하지 않으므로 같은 난수가 있으면 거절된다(E3)
        SessionRequest previous = requests.find(device.getDeviceId(), command.getRentalId(), command.getProof());
        if (previous != null) {
            return previous.isSame(command.getRequestType(), command.getProof())
                    ? evidence(command.getRequestType(), previous.getEvidence())
                    : result(Outcome.REJECTED);
        }
        if (command.getRequestType() == SessionRequestType.LOCK_RESULT) {
            return findLockResult(device, command);
        }
        // 기록을 찾은 다음에 읽어야 그 사이 만료되어 기록이 지워진 요청을 다시 실행하지 않는다(ERD 3.5)
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        DeviceSession session = sessions.find(device.getDeviceId());
        if (session == null || session.getSessionKeyEnc() == null) {
            return result(Outcome.NO_SESSION);
        }
        if (!isProvenBy(device, session.getRentalId(), session.getSessionKeyEnc(), command)) {
            return result(Outcome.REJECTED);
        }
        if (now.isAfter(session.getExpiresAt())) {
            return result(Outcome.SESSION_EXPIRED);
        }
        return command.getRequestType() == SessionRequestType.TEMP_UNLOCK
                ? unlock(candidate, command, now)
                : endSession(candidate, session, command, now);
    }

    private HandleSessionRequestResult unlock(
            LockedCandidate candidate, HandleSessionRequestCommand command, OffsetDateTime now) {
        VirtualDevice device = candidate.device();
        if (device.getLockState() == LockState.OPEN) {
            return result(Outcome.REJECTED);
        }
        UnlockResult unlockResult = candidate.has(AnomalyType.UNLOCK_SENSOR_ERROR)
                ? UnlockResult.SENSOR_ERROR
                : UnlockResult.OPEN_CONFIRMED;
        List<DeviceEvent> events = eventLog.sign(
                candidate,
                now,
                new Draft(
                        DeviceEventType.TEMP_UNLOCK,
                        command.getRentalId(),
                        null,
                        DeviceMessages.tempUnlockContent(unlockResult)));
        SignedValue evidence = events.getFirst().getSigned();
        if (!saveRequest(device, command, evidence, now)) {
            return result(Outcome.REJECTED);
        }
        eventLog.append(events, now);
        devices.open(device.getDeviceId());
        return evidence(command.getRequestType(), evidence);
    }

    private HandleSessionRequestResult endSession(
            LockedCandidate candidate, DeviceSession session, HandleSessionRequestCommand command, OffsetDateTime now) {
        VirtualDevice device = candidate.device();
        List<DeviceEvent> events = eventLog.sign(
                candidate,
                now,
                new Draft(
                        DeviceEventType.SESSION_END, command.getRentalId(), null, DeviceMessages.sessionEndContent()));
        SignedValue evidence = signer.sign(
                candidate,
                DeviceMessages.bytes(DeviceMessages.sessionEndResponse(
                        device, session.getRequestId(), DeviceMessages.original(events.getFirst()), now)));
        if (!saveRequest(device, command, evidence, now)) {
            return result(Outcome.REJECTED);
        }
        eventLog.append(events, now);
        sessions.delete(device.getDeviceId());
        return evidence(command.getRequestType(), evidence);
    }

    /** 실행하기 전에 요청을 기록한다. 이미 기록한 요청이면 실행하지 않는다. */
    private boolean saveRequest(
            VirtualDevice device, HandleSessionRequestCommand command, SignedValue evidence, OffsetDateTime now) {
        return requests.insertIfAbsent(
                        device.getDeviceId(),
                        command.getRentalId(),
                        command.getRequestType(),
                        command.getProof(),
                        evidence,
                        now)
                == 1;
    }

    /** A2. 잠글 때 버린 세션의 키로만 받아 준다(D-SIM-12). 지금 세션은 보지 않고 아무것도 바꾸지 않는다. */
    private HandleSessionRequestResult findLockResult(VirtualDevice device, HandleSessionRequestCommand command) {
        LockResult last = lockResults.find(device.getDeviceId());
        if (last == null
                || last.getRentalId() == null
                || last.getVerifyKeyEnc() == null
                || !isProvenBy(device, last.getRentalId(), last.getVerifyKeyEnc(), command)) {
            return result(Outcome.REJECTED);
        }
        return evidence(command.getRequestType(), last.getSigned());
    }

    private boolean isProvenBy(
            VirtualDevice device, String rentalId, byte[] keyEnc, HandleSessionRequestCommand command) {
        if (!rentalId.equals(command.getRentalId())) {
            return false;
        }
        byte[] key = cipher.decrypt(device.getEncKeyId(), SecretType.SESSION_KEY, device.getDeviceId(), keyEnc);
        return command.getProof().isMadeWith(key, command.getRequestType(), rentalId);
    }

    private static HandleSessionRequestResult evidence(SessionRequestType type, SignedValue evidence) {
        return HandleSessionRequestResult.builder()
                .result(Outcome.OK)
                .evidenceType(type)
                .evidenceKind(
                        type == SessionRequestType.SESSION_END ? EvidenceKind.DEVICE_RESPONSE : EvidenceKind.EVENT)
                .evidence(evidence)
                .build();
    }

    private static HandleSessionRequestResult result(Outcome outcome) {
        return HandleSessionRequestResult.builder().result(outcome).build();
    }
}
