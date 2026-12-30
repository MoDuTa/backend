package com.moduta.account.api.publicapi.dto;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.api.StrictStaffStringDeserializer;
import com.moduta.account.application.signup.RecoverCitizenAccount.Command;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

/** F-ACC-33 시민 계정 복구. 숫자나 불리언을 인증 입력 문자열로 변환하지 않는다. */
public record AccountRecoveryRequest(
        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String previousPhone,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String newPhone,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String verificationId,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String socialProof,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String recoveryCode,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String currentPassword,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String newPassword) {
    public Command command() {
        if (previousPhone == null || newPhone == null || verificationId == null) throw ACC_INVALID_REQUEST.failure();
        return new Command(
                previousPhone, newPhone, verificationId, socialProof, recoveryCode, currentPassword, newPassword);
    }

    @Override
    public String toString() {
        return "RecoveryRequest[redacted]";
    }
}
