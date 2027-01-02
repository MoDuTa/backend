package com.moduta.account.domain;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AccountError implements ErrorCode {
    ACC_BATCH_LIMIT_EXCEEDED(400, "한 번에 보낼 수 있는 수를 넘었습니다."),
    ACC_GUIDANCE_CONFLICT(409, "안내 명단 건수·번호·버전을 확인해 주세요."),
    ACC_MIGRATION_SCOPE_MISMATCH(409, "이관 명단과 요청 범위를 확인해 주세요."),
    ACC_MIGRATION_REPLAY_PURGED(409, "회원 대조값이 파기되어 전체 검사 결과를 재현할 수 없습니다."),
    ACC_MIGRATION_SOURCE_UNAVAILABLE(503, "이관 자료를 확인할 수 없습니다."),
    ACC_SOCIAL_AUTH_INVALID(400, "소셜 인증을 처음부터 다시 진행해 주세요."),
    ACC_RECENT_LOGIN_REQUIRED(403, "보안을 위해 다시 로그인한 뒤 진행해 주세요."),
    ACC_SOCIAL_IDENTITY_MISMATCH(403, "로그인한 계정에 연결된 소셜 계정이 아닙니다."),
    ACC_ACCOUNT_NOT_ACTIVE(409, "지금 계정 상태에서는 할 수 없습니다."),
    ACC_SOCIAL_LINKED_TO_OTHER(409, "이미 다른 모두타 계정에 연결된 소셜 계정입니다."),
    ACC_SOCIAL_LINK_EXISTS(409, "이미 연결된 소셜 계정이 있습니다."),
    ACC_SOCIAL_PROVIDER_UNAVAILABLE(503, "소셜 로그인 제공자가 응답하지 않습니다. 잠시 후 다시 시도해 주세요."),
    ACC_INVALID_REQUEST(400, "입력값을 확인해 주세요."),
    ACC_MANAGER_NAME_INVALID(400, "담당자 이름을 확인해 주세요."),
    ACC_PASSWORD_MISMATCH(400, "현재 비밀번호가 맞지 않습니다."),
    ACC_TOKEN_INVALID(401, "다시 로그인해 주세요."),
    ACC_TOKEN_REUSED(401, "보안을 위해 로그아웃됐습니다. 다시 로그인해 주세요."),
    ACC_LOGOUT_ONLY(403, "지금은 로그아웃만 할 수 있습니다."),
    ACC_REQUESTER_INVALID(403, "요청한 계정을 확인할 수 없습니다."),
    ACC_CONSENT_NOT_APPROVED(409, "동의가 아직 확인되지 않았습니다."),
    ACC_FIRST_LOGIN_PROOF_INVALID(409, "인증이 만료됐습니다. 전화번호 인증부터 다시 해 주세요."),
    ACC_FIRST_LOGIN_IDENTITY_MISMATCH(409, "입력한 정보가 기존 서비스의 등록 정보와 다릅니다. 등록 정보를 확인해 주세요."),
    ACC_FIRST_LOGIN_UNAVAILABLE(409, "첫 로그인을 진행할 수 없습니다. 로그인하거나 기존 기관에 문의해 주세요."),
    ACC_SERVICE_NOT_OPENED(409, "아직 서비스 개시 전입니다. 개시 뒤에 이용해 주세요."),
    ACC_CONSENT_INPUT_CONFLICT(409, "처음 제출한 동의 내용과 다릅니다."),
    ACC_CONSENT_REJECTED(409, "동의 내용을 확인할 수 없습니다. 약관을 다시 확인하고 제출해 주세요."),
    ACC_REPHONE_PROOF_INVALID(409, "인증이 만료됐습니다. 다시 로그인해 주세요."),
    ACC_PHONE_UNAVAILABLE(409, "이 전화번호로는 진행할 수 없습니다. 로그인, 이관 회원 첫 로그인, 아이디 찾기 또는 고객센터를 이용해 주세요."),
    ACC_LOGIN_ID_TAKEN(409, "이미 쓰이는 아이디입니다. 다른 아이디를 입력해 주세요."),
    ACC_RESET_FAILED(409, "비밀번호를 재설정하지 못했습니다. 처음부터 다시 진행해 주세요."),
    ACC_PASSWORD_SAME(409, "지금 비밀번호나 로그인 ID와 다른 비밀번호를 입력해 주세요."),
    ACC_SIGNUP_IN_PROGRESS(409, "가입이 진행 중입니다. 잠시 후 다시 시도해 주세요."),
    ACC_SIGNUP_PROOF_INVALID(409, "가입 인증이 만료됐거나 입력이 처음과 다릅니다. 인증부터 다시 해 주세요."),
    ACC_TENANT_NOT_ENDED(409, "운영 종료가 반영되지 않은 지자체입니다."),
    ACC_TENANT_ENDED(409, "운영이 종료된 지자체입니다."),
    ACC_REAUTH_PROOF_INVALID(409, "본인 확인이 만료됐습니다. 다시 인증해 주세요."),
    ACC_WITHDRAWAL_RECEIPT_EXPIRED(409, "확인 기간이 지났습니다. 탈퇴를 새로 신청해 주세요."),
    ACC_CONSENT_REQUIRED(400, "탈퇴 동의와 소멸 동의가 필요합니다."),
    ACC_WITHDRAWAL_IN_PROGRESS(409, "탈퇴를 처리하고 있습니다. 결과를 확인해 주세요."),
    ACC_CODE_NOT_VERIFIED(400, "인증 근거를 확인할 수 없습니다."),
    ACC_CODE_RESEND_LIMITED(429, "아직 다시 인증을 요청할 수 없습니다."),

    ACC_ROLE_NOT_ISSUABLE(403, "발급할 수 없는 역할입니다."),
    ACC_LOOKUP_LIMIT_EXCEEDED(400, "한 번에 조회할 수 있는 수를 넘었습니다."),
    ACC_USER_LOOKUP_DENIED(403, "이용자 정보를 볼 수 없습니다."),
    ACC_DRIVER_NOT_FOUND(404, "그 지자체의 배송기사가 아닙니다."),
    ACC_TENANT_NOT_FOUND(404, "지자체를 찾을 수 없습니다."),
    ACC_ACCOUNT_NOT_FOUND(404, "대상을 찾을 수 없습니다."),
    ACC_ACCOUNT_TERMINATED(409, "운영 종료로 중지된 계정입니다."),
    ACC_BILLING_OPERATOR_REPLACE_DENIED(409, "청구 운영 담당자는 교체할 수 없습니다. 새 계정을 발급해 주세요."),
    ACC_CENTRAL_MASTER_EXISTS(409, "중앙 MASTER가 이미 있습니다. 교체·재발급을 이용해 주세요."),
    ACC_CHANGE_NOT_ALLOWED(409, "이 계정은 중지·재개할 수 없습니다. 교체·재발급을 이용해 주세요."),
    ACC_DRIVER_STOP_IN_PROGRESS(409, "계정 중지를 처리하고 있습니다. 결과를 먼저 확인해 주세요."),
    ACC_REISSUE_IN_PROGRESS(409, "다른 재발급을 처리하고 있습니다. 원래 요청의 결과를 확인해 주세요."),
    ACC_REQUEST_CONFLICT(409, "같은 요청 번호에 다른 내용이 들어왔습니다."),
    ACC_STATE_NOT_ALLOWED(409, "지금 계정 상태에서는 할 수 없는 작업입니다."),
    ACC_STATE_VERSION_MISMATCH(409, "계정 상태가 바뀌었습니다. 다시 조회해 주세요."),
    ACC_MANUAL_CHECK_NOT_FOUND(404, "수동 확인 건을 찾을 수 없습니다."),
    ACC_MANUAL_CHECK_CLOSED(409, "이미 닫힌 수동 확인 건입니다."),
    ACC_MANUAL_CHECK_KIND_NOT_ALLOWED(409, "이 건에는 쓸 수 없는 처리입니다."),
    ACC_MANUAL_CHECK_IN_PROGRESS(409, "다른 재확인이 실행 중입니다. 잠시 후 다시 시도해 주세요."),
    ACC_WITHDRAWAL_NOT_FOUND(404, "탈퇴 요청을 찾을 수 없습니다."),
    ACC_WITHDRAWAL_NOT_CONFIRMED(409, "확정되지 않은 탈퇴 요청입니다."),
    ACC_ASSIGN_SEQ_MISMATCH(409, "배정이 바뀌었습니다. 다시 조회해 주세요."),
    ACC_OPERATOR_NOT_ACTIVE(409, "사용 중지된 담당자에게는 배정할 수 없습니다."),
    ACC_OPERATOR_ASSIGNMENT_REMAINS(409, "배정된 수동 확인 건이 남아 있습니다. 다른 담당자에게 넘긴 뒤 다시 시도해 주세요."),
    ACC_STOP_REQUEST_MISMATCH(409, "중지 내역이 바뀌었습니다. 다시 조회해 주세요."),
    ACC_TENANT_NOT_MANAGEABLE(409, "지금 지자체 상태에서는 계정을 관리할 수 없습니다."),
    ACC_RESULT_UNCONFIRMED(503, "결과를 확인할 수 없습니다. 잠시 후 다시 조회해 주세요."),
    ACC_TENANT_CHECK_UNAVAILABLE(503, "지자체 상태를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    ACC_LOGIN_FAILED(401, "아이디 또는 비밀번호를 확인해 주세요."),
    ACC_ACCOUNT_STOPPED(403, "사용이 중지된 계정입니다. 상위 관리자에게 문의해 주세요."),
    ACC_TENANT_TERMINATED(403, "운영이 종료된 지자체의 계정입니다."),
    ACC_TEMP_PASSWORD_EXPIRED(403, "임시 비밀번호가 만료됐습니다. 상위 관리자에게 재발급을 요청해 주세요."),
    ACC_CREDENTIAL_CHANGED(409, "비밀번호나 세션이 바뀌었습니다. 다시 로그인해 주세요."),
    ACC_SESSION_NOT_ISSUED(409, "로그인을 완료하지 못했습니다. 다시 로그인해 주세요."),
    ACC_SESSION_CHECK_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요."),
    ACC_SESSION_SYNC_FAILED(503, "잠시 후 다시 시도해 주세요."),
    ACC_TEMPORARY_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요.");
    private final int status;
    private final String message;

    public BusinessException failure() {
        return new BusinessException(this);
    }
}
