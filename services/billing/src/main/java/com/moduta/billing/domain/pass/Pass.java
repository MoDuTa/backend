package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.copy.PolicyVersion.PartialRefund;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Instant;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 회원이 한 지자체에서 쓰는 이용권(R-BIL-03). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Pass {

    @Id
    private String passId;

    private String userId;
    private String tenantId;

    @Enumerated(EnumType.STRING)
    private PassIssueType issueType;

    /** 구매로 발급한 이용권만 있다. */
    private @Nullable String orderId;

    /** 승계 이용권만 있다. */
    private @Nullable String successionRequestId;

    /** 무료·승계 이용권은 원 결제가 없다. */
    private @Nullable String paymentId;

    private @Nullable String paymentItemId;

    private String productName;
    private int price;

    /** 1회 이용 시간(분) */
    private int rideMinutes;

    /** 유효기간(일) */
    private int validDays;

    /** 미사용 환불 신청 기한(일). 구매할 때의 값이고 승계 이용권은 null */
    private @Nullable Integer refundWindowDays;

    @Enumerated(EnumType.STRING)
    private @Nullable PartialRefund partialRefund;

    /** 결제 성공 시각. 환불 신청 기한의 기준 */
    private @Nullable OffsetDateTime paidAt;

    private OffsetDateTime issuedAt;
    private @Nullable OffsetDateTime startedAt;

    /** 첫 유효 대여 때 정해진다. 사용 전이면 null. 쓰기 시작한 승계 이용권은 원래 만료 시각이다 */
    private @Nullable OffsetDateTime expiresAt;

    /** 이미 쓰기 시작한 승계 이용권이라 원래 시작·만료 시각을 그대로 두는지(D-BIL-30) */
    private boolean isExpiryFixed;

    /** 유효 대여 횟수 */
    private int validUseCount;

    @Enumerated(EnumType.STRING)
    private PassStatus status;

    /** 주문에 저장한 조건으로 발급한다. 유효기간은 첫 유효 대여부터 센다. */
    private static Pass issue(String passId, PurchaseOrder order, OffsetDateTime issuedAt) {
        Pass pass = new Pass();
        pass.passId = passId;
        pass.userId = order.getUserId();
        pass.tenantId = order.getTenantId();
        pass.issueType = PassIssueType.PURCHASE;
        pass.orderId = order.getOrderId();
        pass.productName = order.getProductName();
        pass.price = order.getPrice();
        pass.rideMinutes = order.getRideMinutes();
        pass.validDays = order.getValidDays();
        pass.refundWindowDays = order.getRefundWindowDays();
        pass.partialRefund = order.getPartialRefund();
        pass.issuedAt = issuedAt;
        pass.status = PassStatus.ISSUED;
        return pass;
    }

    /** 무료 이용권. 원 결제가 없다(D-BIL-03). */
    public static Pass issueFree(String passId, PurchaseOrder order, OffsetDateTime issuedAt) {
        return issue(passId, order, issuedAt);
    }

    public static Pass issuePaid(
            String passId,
            PurchaseOrder order,
            String paymentId,
            String paymentItemId,
            OffsetDateTime paidAt,
            OffsetDateTime issuedAt) {
        Pass pass = issue(passId, order, issuedAt);
        pass.paymentId = paymentId;
        pass.paymentItemId = paymentItemId;
        pass.paidAt = paidAt;
        return pass;
    }

    /** 승계 이용권. 0원이고 원 결제가 없다. 쓰기 시작한 것은 원래 시작·만료 시각을 그대로 둔다(D-BIL-31·32). */
    public static Pass issueSuccession(
            String passId,
            String userId,
            String tenantId,
            String successionRequestId,
            SuccessionTerms terms,
            OffsetDateTime issuedAt) {
        Pass pass = new Pass();
        pass.passId = passId;
        pass.userId = userId;
        pass.tenantId = tenantId;
        pass.issueType = PassIssueType.SUCCESSION;
        pass.successionRequestId = successionRequestId;
        pass.productName = terms.productName();
        pass.rideMinutes = terms.rideMinutes();
        pass.validDays = terms.validDays();
        pass.issuedAt = issuedAt;
        pass.startedAt = terms.startedAt();
        pass.expiresAt = terms.expiresAt();
        pass.isExpiryFixed = terms.expiresAt() != null;
        pass.status = PassStatus.ISSUED;
        return pass;
    }

    public boolean isOwnedBy(String otherUserId, String otherTenantId) {
        return userId.equals(otherUserId) && tenantId.equals(otherTenantId);
    }

    /** 만료 시각이 되면 만료다. */
    public boolean isExpired(Instant now) {
        return expiresAt != null && !expiresAt.toInstant().isAfter(now);
    }

    /** 만료 전 발급이나 환불 중이라 같은 지자체의 이용권을 새로 살 수 없는지(D-BIL-01) */
    public boolean isHeld(Instant now) {
        return status == PassStatus.REFUNDING || (status == PassStatus.ISSUED && !isExpired(now));
    }

    /** 대여할 수 있으면 null */
    public @Nullable RentalRejectReason findRejectReason(Instant now) {
        return switch (status) {
            case ISSUED -> isExpired(now) ? RentalRejectReason.PASS_EXPIRED : null;
            case REFUNDING -> RentalRejectReason.PASS_REFUNDING;
            case REFUNDED, VOID -> RentalRejectReason.PASS_NOT_FOUND;
        };
    }

    /**
     * 화면 상태(R-BIL-03). 위에서부터 처음 맞는 것이다.
     *
     * @param isRestricted 전국 미납이나 지자체 운영 제한으로 쓸 수 없는지
     */
    public PassDisplayStatus findDisplayStatus(boolean isRestricted, Instant now) {
        return switch (status) {
            case REFUNDING -> PassDisplayStatus.REFUNDING;
            case REFUNDED -> PassDisplayStatus.REFUNDED;
            case VOID -> PassDisplayStatus.VOID;
            case ISSUED -> {
                if (isExpired(now)) {
                    yield PassDisplayStatus.EXPIRED;
                }
                if (isRestricted) {
                    yield PassDisplayStatus.UNAVAILABLE;
                }
                yield expiresAt == null ? PassDisplayStatus.UNUSED : PassDisplayStatus.VALID;
            }
        };
    }
}
