package com.moduta.policy.domain;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum PolicyError implements ErrorCode {
    POL_INVALID_INPUT(400, "입력값을 확인해 주세요."),
    POL_FORBIDDEN(403, "권한이 없습니다."),
    POL_TENANT_MISMATCH(403, "대상 지자체가 호출 지역과 다릅니다."),
    POL_TENANT_NOT_FOUND(404, "지자체를 찾을 수 없습니다."),
    POL_TENANT_NOT_SAVABLE(409, "지금 상태의 지자체에는 저장할 수 없습니다."),
    POL_REFUND_RULE_REQUIRED(409, "환불 기준을 먼저 정해 주세요."),
    POL_FEE_OUT_OF_RANGE(409, "최대 초과 요금이 저장 범위를 초과합니다."),
    POL_RULE_MISMATCH(409, "제출한 조건이 계산 결과와 다릅니다."),
    POL_PRODUCT_CONFLICT(409, "상품 구성을 확인해 주세요."),
    POL_SNAPSHOT_UNAVAILABLE(503, "정책 원본을 확인하지 못했습니다."),
    POL_DOCUMENT_NOT_PUBLIC(404, "공개된 문서가 아닙니다."),
    POL_VERSION_NOT_FOUND(404, "버전을 찾을 수 없습니다."),
    POL_BASE_CHANGED(409, "다른 변경이 먼저 반영됐습니다. 최신 일정으로 다시 검토해 주세요."),
    POL_RESERVATION_INVALID(409, "대상 예약이 이미 시행됐거나 취소됐습니다."),
    POL_SCHEDULE_INVALID(409, "시행 시각을 확인해 주세요."),
    POL_REVIEW_INCOMPLETE(409, "영향받는 예약의 검토가 끝나지 않았습니다."),
    POL_IMPORT_NOT_FOUND(404, "검토할 이관 자료가 없습니다."),
    POL_IMPORT_INCOMPLETE(409, "확인이 필요한 정책 항목이 남았습니다."),
    POL_KEY_CONFLICT(409, "이전 요청과 내용이 다릅니다."),
    POL_IMPORT_CONFLICT(409, "최신 원본 차수와 확정 여부를 확인해 주세요.") {
        @Override
        public boolean isFinal() {
            return true;
        }
    },
    POL_CONSENT_CLEARED(409, "정리된 가입 요청입니다."),
    POL_MEMBER_WITHDRAWN(409, "탈퇴한 회원입니다."),
    POL_CONSENT_INPUT_CONFLICT(409, "처음 제출한 내용과 다릅니다."),
    POL_PRESENTATION_EXPIRED(409, "동의 목록이 만료됐습니다."),
    POL_PRESENTATION_MISMATCH(409, "동의 목록과 제출 내용이 맞지 않습니다."),
    POL_REQUIRED_NOT_AGREED(409, "필수 항목에 동의해야 합니다."),
    POL_TENANT_STATUS_UNAVAILABLE(503, "지자체 상태를 확인하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    POL_PRESENTATION_UNAVAILABLE(503, "동의 목록을 만들지 못했습니다. 다시 조회해 주세요."),
    POL_CONSENT_HISTORY_UNAVAILABLE(503, "동의 이력을 불러오지 못했습니다."),
    POL_CONSENT_UNCONFIRMED(503, "동의 기록 결과를 확인하지 못했습니다."),
    POL_TEMPORARY_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요.");
    private final int status;
    private final String message;

    public BusinessException failure() {
        return new BusinessException(this);
    }
}
