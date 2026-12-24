package com.moduta.rental.regional.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.ErrorCode;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.copy.DeviceKeyMatch;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.SignedValue;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 단말 메시지의 키와 서명을 확인한다(F-RNT-16 1단계, E1, E2). */
@Component
@RequiredArgsConstructor
class DeviceMessageVerifier {

    private final BikeCopyRepository bikes;
    private final DeviceAnomalies anomalies;
    private final DatabaseTime databaseTime;

    /** @throws DeviceMessageRejectedException 등록되지 않은 자전거거나 서명이 맞지 않을 때. 이상 건을 남긴 뒤 던진다 */
    DeviceMessage verify(ReceiveDeviceMessageCommand command) {
        DeviceMessage message = decode(command);
        Optional<DeviceKeyMatch> match =
                bikes.matchKey(message.bikeNo(), message.key().bytes(), message.receivedAt());
        if (match.isEmpty()) {
            throw reject(message, SignatureFault.UNKNOWN_BIKE, RentalErrorCode.RNT_BIKE_NOT_FOUND);
        }
        boolean isCurrentKey = switch (match.get()) {
            case CURRENT -> true;
            case PREVIOUS -> false;
            case EXPIRED -> throw rejectSignature(message, SignatureFault.EXPIRED_KEY);
            case UNKNOWN -> throw rejectSignature(message, SignatureFault.UNKNOWN_KEY);
        };
        if (!message.key().hasSigned(message.body())) {
            throw rejectSignature(message, SignatureFault.MESSAGE_SIGNATURE);
        }
        return new DeviceMessage(
                message.bikeNo(), message.key(), isCurrentKey, message.body(), message.events(), message.receivedAt());
    }

    private DeviceMessage decode(ReceiveDeviceMessageCommand command) {
        OffsetDateTime receivedAt = databaseTime.now().atOffset(ZoneOffset.UTC);
        try {
            List<SignedValue> events = command.getEvents().stream()
                    .map(event -> SignedValue.of(event.getSignedPayload(), event.getSignature()))
                    .toList();
            return new DeviceMessage(
                    command.getBikeNo(),
                    DeviceKey.of(command.getDeviceKey()),
                    false,
                    SignedValue.of(command.getSignedPayload(), command.getSignature()),
                    events,
                    receivedAt);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
    }

    private DeviceMessageRejectedException rejectSignature(DeviceMessage message, SignatureFault fault) {
        return reject(message, fault, RentalErrorCode.RNT_DEVICE_SIGNATURE_INVALID);
    }

    private DeviceMessageRejectedException reject(DeviceMessage message, SignatureFault fault, ErrorCode errorCode) {
        anomalies.leaveBadSignature(message, fault);
        return new DeviceMessageRejectedException(errorCode);
    }
}
