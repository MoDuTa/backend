package com.moduta.simulator.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult.Outcome;
import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.DeviceEventType;
import com.moduta.simulator.domain.device.DeviceSecretCipher;
import com.moduta.simulator.domain.device.DeviceSecretCipher.SecretType;
import com.moduta.simulator.domain.device.DeviceSession;
import com.moduta.simulator.domain.device.DeviceSessionRepository;
import com.moduta.simulator.domain.device.HpkeBox;
import com.moduta.simulator.domain.device.HpkeBox.EphemeralKeys;
import com.moduta.simulator.domain.device.PendingEventRepository;
import com.moduta.simulator.domain.device.PermitPurpose;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.UnlockAttempt;
import com.moduta.simulator.domain.device.UnlockAttemptRepository;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.serverkey.ServerKeyRepository;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ObjectNode;

/**
 * F-SIM-07 단말 응답 주기. 서버가 서명한 허가 토큰을 확인하고 단말 난수와 임시 공개키를 담은 단말 응답에 서명한다.
 *
 * <p>이미 해제를 실행한 요청이면 난수를 다시 내지 않고 그 요청의 해제 기록으로 답한다(A2, D-SIM-31). 다른 대여의 사건은 봉인해서만 준다(D-SIM-39).
 */
@Service
@RequiredArgsConstructor
public class RespondToPermitToken {

    private static final int NONCE_BYTES = 16;
    private static final int NONCE_SECONDS = 10;

    private final CandidateLocker candidates;
    private final PermitReader permits;
    private final UnlockAttemptRepository attempts;
    private final DeviceSessionRepository sessions;
    private final PendingEventRepository pendingEvents;
    private final ServerKeyRepository serverKeys;
    private final DeviceSecretCipher cipher;
    private final DeviceSigner signer;
    private final DatabaseTime databaseTime;
    private final SecureRandom random = new SecureRandom();

    @Transactional
    public RespondToPermitTokenResult execute(String candidateId, SignedValue permitToken) {
        LockedCandidate candidate = candidates.lock(candidateId);
        PermitToken token = candidate == null ? null : permits.readToken(candidate.device(), permitToken);
        if (candidate == null || token == null) {
            return RespondToPermitTokenResult.builder()
                    .result(Outcome.NO_RESPONSE)
                    .build();
        }
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        VirtualDevice device = candidate.device();
        List<DeviceEvent> pending =
                pendingEvents.findOldest(device.getDeviceId(), device.getTenantId(), Integer.MAX_VALUE);
        ObjectNode response = respond(candidate, token, pending, now);
        return RespondToPermitTokenResult.builder()
                .result(Outcome.OK)
                .deviceResponse(signer.sign(candidate, DeviceMessages.bytes(response)))
                .sealedRecords(candidate.isFake() ? null : seal(device, pending))
                .build();
    }

    private ObjectNode respond(
            LockedCandidate candidate, PermitToken token, List<DeviceEvent> pending, OffsetDateTime now) {
        VirtualDevice device = candidate.device();
        DeviceSession session = sessions.find(device.getDeviceId());
        boolean hasSession = session != null && session.getSessionKeyEnc() != null;
        if (token.purpose() == PermitPurpose.STATUS_CHECK) {
            return DeviceMessages.response(token, device, null, null, hasSession, List.of(), now);
        }
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        EphemeralKeys keys = HpkeBox.createEphemeralKeys();
        // 가짜 후보의 난수는 저장하지 않는다. 진짜 단말이 낸 난수와 해제 기록이 그대로 남는다(D-SIM-40)
        if (!candidate.isFake() && !issueNonce(device, token, nonce, keys, now)) {
            List<ObjectNode> executed = executedEvents(device, token.requestId(), pending);
            return DeviceMessages.response(token, device, null, null, hasSession, executed, now);
        }
        return DeviceMessages.response(
                token, device, base64(nonce), base64(keys.getPublicKey()), hasSession, List.of(), now);
    }

    private boolean issueNonce(
            VirtualDevice device, PermitToken token, byte[] nonce, EphemeralKeys keys, OffsetDateTime now) {
        byte[] privateKeyEnc = cipher.encrypt(
                device.getEncKeyId(), SecretType.EPHEMERAL_PRIVATE_KEY, device.getDeviceId(), keys.getPrivateKey());
        return attempts.issueNonceIfNotExecuted(
                        device,
                        token.requestId(),
                        token.purpose(),
                        token.issueNo(),
                        nonce,
                        privateKeyEnc,
                        now,
                        now.plusSeconds(NONCE_SECONDS))
                == 1;
    }

    /** 그 요청의 해제 실행과 결과. 아직 확인받지 못한 사건은 원문의 값 그대로, 확인받아 지운 사건은 남은 기록으로 만든다. */
    private List<ObjectNode> executedEvents(VirtualDevice device, String requestId, List<DeviceEvent> pending) {
        UnlockAttempt attempt = Objects.requireNonNull(attempts.find(device.getDeviceId(), requestId));
        Map<Long, DeviceEvent> bySeq =
                pending.stream().collect(Collectors.toMap(DeviceEvent::getEventSeq, Function.identity()));
        // 재부팅하면 부팅 시각이 바뀌어 경과 시간을 알 수 없다
        Long elapsedMs = attempt.getBootNo() == device.getBootNo()
                ? device.elapsedMsAt(Objects.requireNonNull(attempt.getExecutedAt()))
                : null;
        List<ObjectNode> events = new ArrayList<>();
        events.add(executedEvent(
                bySeq,
                Objects.requireNonNull(attempt.getExecEventSeq()),
                DeviceEventType.UNLOCK_EXEC,
                requestId,
                attempt,
                elapsedMs,
                DeviceMessages.unlockExecContent(attempt.getPurpose(), null)));
        if (attempt.getResult() != null && attempt.getResultEventSeq() != null) {
            events.add(executedEvent(
                    bySeq,
                    attempt.getResultEventSeq(),
                    DeviceEventType.UNLOCK_RESULT,
                    requestId,
                    attempt,
                    elapsedMs,
                    DeviceMessages.unlockResultContent(attempt.getPurpose(), attempt.getResult(), null)));
        }
        return events;
    }

    private static ObjectNode executedEvent(
            Map<Long, DeviceEvent> pending,
            long eventSeq,
            DeviceEventType type,
            String requestId,
            UnlockAttempt attempt,
            @Nullable Long elapsedMs,
            ObjectNode content) {
        DeviceEvent original = pending.get(eventSeq);
        return original != null
                ? DeviceMessages.original(original)
                : DeviceMessages.event(
                        eventSeq, type, attempt.getRentalId(), requestId, attempt.getBootNo(), elapsedMs, content);
    }

    /** 미전송 사건을 그 지자체의 봉인 공개키로 묶는다. 앱과 다음 이용자는 내용을 읽지 못한다. */
    private @Nullable SignedValue seal(VirtualDevice device, List<DeviceEvent> pending) {
        if (pending.isEmpty()) {
            return null;
        }
        byte[] sealKey = Objects.requireNonNull(serverKeys.findSealKey(device.getTenantId()));
        byte[] records = DeviceMessages.bytes(DeviceMessages.sealedRecords(pending));
        return signer.sign(device, HpkeBox.sealRecords(sealKey, device.getBikeNo(), records));
    }

    private static String base64(byte[] value) {
        return Base64.getEncoder().encodeToString(value);
    }
}
