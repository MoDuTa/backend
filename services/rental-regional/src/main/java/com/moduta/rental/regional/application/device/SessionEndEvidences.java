package com.moduta.rental.regional.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.domain.device.DeviceEventType;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 반납 확인 실패 신고에 실려 온 세션 종료 증거를 신고와 함께 남긴다(F-RNT-06 5단계, S2). */
@Component
@RequiredArgsConstructor
public class SessionEndEvidences {

    private static final String CLIENT_REF = "session-end";

    private final AppEvidenceReader reader;
    private final AppEvidenceJudge judge;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /**
     * 신고를 접수하고, 접수했으면 증거도 같은 트랜잭션에서 남긴다.
     *
     * <p>형식이나 서명이 틀렸거나 이 대여의 것이 아닌 증거는 버리고 신고만 접수한다. 서명은 잠그기 전에 확인하므로 트랜잭션 밖에서 부른다.
     *
     * @param evidence 시민 앱이 받아 둔 증거. 없으면 null
     * @param intake 신고 접수. 트랜잭션 안에서 부르며, 다시 훑으면 여러 번 부른다
     * @param isAccepted 신고를 접수했는지
     */
    public <T> T receive(
            String rentalId,
            String bikeNo,
            @Nullable SignedText evidence,
            Supplier<T> intake,
            Predicate<T> isAccepted) {
        OffsetDateTime receivedAt = databaseTime.now().atOffset(ZoneOffset.UTC);
        return Optional.ofNullable(evidence)
                .flatMap(AppEvidenceReader::decode)
                .flatMap(value -> reader.read(
                        bikeNo, new AppEvidence(CLIENT_REF, EvidenceKind.DEVICE_RESPONSE, value), receivedAt))
                .filter(read -> isSessionEndOf(rentalId, read))
                .map(read -> judge.judgeAfterIntake(bikeNo, receivedAt, read, intake, isAccepted))
                .orElseGet(() -> Objects.requireNonNull(transaction.execute(status -> intake.get())));
    }

    /** 세션 종료 증거는 허가 토큰 없이 만들어 요청 번호로 대조할 수 없으므로 담긴 세션 종료 사건의 대여 번호를 본다(D-RNT-165). */
    private static boolean isSessionEndOf(String rentalId, ReadEvidence evidence) {
        DeviceResponse response = evidence.response();
        return response != null
                && response.purpose() == DeviceResponse.Purpose.SESSION_END
                && evidence.events().stream()
                        .flatMap(received -> Stream.ofNullable(received.event()))
                        .anyMatch(event ->
                                event.type() == DeviceEventType.SESSION_END && rentalId.equals(event.rentalId()));
    }
}
