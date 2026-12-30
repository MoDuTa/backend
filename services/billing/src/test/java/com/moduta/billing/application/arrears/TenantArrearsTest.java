package com.moduta.billing.application.arrears;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.arrears.dto.ArrearsResult;
import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.ArrearsUserCursor;
import com.moduta.billing.application.arrears.dto.ArrearsUserResult;
import com.moduta.billing.application.arrears.dto.ArrearsUsersResult;
import com.moduta.billing.application.arrears.dto.GetUserArrearsQuery;
import com.moduta.billing.application.arrears.dto.ListArrearsUsersQuery;
import com.moduta.billing.application.arrears.dto.ReceivableResult;
import com.moduta.billing.application.arrears.dto.UserArrearsResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** F-BIL-09. 지자체 001에서 U1은 미납 2건, U2는 납부 완료 1건, U3은 이용권만 있고, U4는 002에만 미납이 있다. */
@BillingTest
@TestPropertySource(properties = "moduta.billing.user-verify-key=" + TenantArrearsTest.KEY)
class TenantArrearsTest {

    static final String KEY = "test-only-user-verify-key";

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    ListArrearsUsers listArrearsUsers;

    @Autowired
    GetUserArrears getUserArrears;

    @Autowired
    GetReceivable getReceivable;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addArrears() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addArrears("A2", "U1", "001", 2_000);
        fixture.addArrears("A3", "U1", "002", 9_000);
        fixture.addArrears("B1", "U2", "001", 700);
        fixture.addArrears("D1", "U4", "002", 100);
        fixture.addPass("P3", "U3", "001");
        jdbc.sql("UPDATE arrears SET occurred_at = occurred_at - interval '1 hour' WHERE arrears_id = 'A1'")
                .update();
        jdbc.sql("""
                UPDATE arrears SET status = 'PAID', paid_amount = amount, payment_id = 'PAY-0', payment_item_id = 'ITEM-0',
                       paid_at = occurred_at
                WHERE arrears_id = 'B1'
                """).update();
    }

    @Test
    @DisplayName("F-BIL-09 1·2단계 소속 지자체의 미수금과 미납이 있는 이용자만 주고, 다른 지자체의 미납은 넣지 않는다")
    void listsUnpaidUsers() {
        ArrearsUsersResult result = list(null, ArrearsScope.UNPAID, null, 20);

        assertThat(result.getReceivable().getTotalAmount()).isEqualTo(5_000);
        assertThat(result.getReceivable().getCount()).isEqualTo(2);
        assertThat(result.getPage().items())
                .usingRecursiveFieldByFieldElementComparator()
                .containsExactly(user("U1", 5_000, 2));
    }

    @Test
    @DisplayName("F-BIL-09 2단계 납부 완료를 포함하면 지금 미납이 없는 이용자도 주고, 한 명씩 넘겨도 빠지지 않는다")
    void pagesAllUsers() {
        ArrearsUsersResult first = list(null, ArrearsScope.ALL, null, 1);
        ArrearsUsersResult second = list(null, ArrearsScope.ALL, first.getPage().nextKey(), 1);

        assertThat(first.getPage().items())
                .extracting(ArrearsUserResult::getUserId)
                .containsExactly("U1");
        assertThat(second.getPage().items())
                .usingRecursiveFieldByFieldElementComparator()
                .containsExactly(user("U2", 0, 0));
        assertThat(second.getPage().nextKey()).isNull();
    }

    @Test
    @DisplayName("F-BIL-09·D-BIL-08 회원 번호로 찾으면 미납이 없어도 이 지자체를 이용한 회원을 주고, 이용한 적이 없으면 빈 목록이다")
    void findsUser() {
        assertThat(list("U1", ArrearsScope.UNPAID, null, 20).getPage().items())
                .usingRecursiveFieldByFieldElementComparator()
                .containsExactly(user("U1", 5_000, 2));
        assertThat(list("U2", ArrearsScope.UNPAID, null, 20).getPage().items())
                .usingRecursiveFieldByFieldElementComparator()
                .containsExactly(user("U2", 0, 0));
        assertThat(list("U3", ArrearsScope.UNPAID, null, 20).getPage().items())
                .usingRecursiveFieldByFieldElementComparator()
                .containsExactly(ArrearsUserResult.builder().userId("U3").build());
        assertThat(list("U4", ArrearsScope.ALL, null, 20).getPage().items()).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-09 3단계·D-BIL-62 확인값에 지자체, 이번에 답한 회원, 5분 뒤 만료 시각을 담아 서명한다")
    void signsUsers() throws Exception {
        ArrearsUsersResult result = list(null, ArrearsScope.ALL, null, 1);

        String[] token = result.getVerification().token().split("\\.", -1);
        assertThat(token).hasSize(2);
        assertThat(JSON.readTree(Base64.getUrlDecoder().decode(token[0]))).isEqualTo(JSON.readTree("""
                {"tenantId":"001","userIds":["U1"],"expiresAt":"2026-12-24T00:05:00Z"}"""));
        assertThat(result.getVerification().expiresAt()).isEqualTo(START.plusMinutes(5));
        assertThat(token[1]).isEqualTo(hmac(token[0]));
        assertThat(list("U4", ArrearsScope.ALL, null, 20).getVerification().token())
                .satisfies(empty -> assertThat(new String(
                                Base64.getUrlDecoder().decode(empty.substring(0, empty.indexOf('.'))),
                                StandardCharsets.UTF_8))
                        .contains("\"userIds\":[]"));
    }

    @Test
    @DisplayName("F-BIL-09 2단계 고른 회원의 소속 지자체 미납만 건별로 주고 그 회원 한 명의 확인값을 붙인다")
    void getsUser() {
        UserArrearsResult result = get("U1", ArrearsScope.UNPAID);

        assertThat(result.getPage().items())
                .extracting(ArrearsResult::getArrearsId)
                .containsExactly("A1", "A2");
        String token = result.getVerification().token();
        assertThat(new String(
                        Base64.getUrlDecoder().decode(token.substring(0, token.indexOf('.'))), StandardCharsets.UTF_8))
                .contains("\"userIds\":[\"U1\"]");
        assertThat(get("U2", ArrearsScope.UNPAID).getPage().items()).isEmpty();
        assertThat(get("U2", ArrearsScope.ALL).getPage().items()).hasSize(1);
        assertThat(get("U3", ArrearsScope.ALL).getPage().items()).isEmpty();
    }

    @Test
    @DisplayName("API-BIL-12 이 지자체를 이용한 적이 없는 회원은 없는 회원과 똑같이 404다")
    void hidesOtherTenant() {
        for (String userId : List.of("U4", "NONE")) {
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> get(userId, ArrearsScope.ALL))
                    .extracting(BusinessException::getErrorCode)
                    .isEqualTo(BillingErrorCode.BIL_USER_NOT_FOUND);
        }
    }

    @Test
    @DisplayName("API-BIL-13 소속 지자체의 현재 미수금을 조회 시각과 함께 주고, 미납이 없으면 0원이다")
    void getsReceivable() {
        assertThat(getReceivable.execute("001"))
                .usingRecursiveComparison()
                .withComparatorForType(Comparator.comparing(OffsetDateTime::toInstant), OffsetDateTime.class)
                .isEqualTo(ReceivableResult.builder()
                        .tenantId("001")
                        .totalAmount(5_000)
                        .count(2)
                        .asOf(START)
                        .build());
        assertThat(getReceivable.execute("003").getTotalAmount()).isZero();
    }

    private ArrearsUsersResult list(
            @Nullable String userId, ArrearsScope scope, @Nullable ArrearsUserCursor after, int size) {
        return listArrearsUsers.execute(ListArrearsUsersQuery.builder()
                .tenantId("001")
                .userId(userId)
                .scope(scope)
                .after(after)
                .size(size)
                .build());
    }

    private UserArrearsResult get(String userId, ArrearsScope scope) {
        return getUserArrears.execute(GetUserArrearsQuery.builder()
                .tenantId("001")
                .userId(userId)
                .scope(scope)
                .size(20)
                .build());
    }

    private static ArrearsUserResult user(String userId, long amount, long count) {
        return ArrearsUserResult.builder()
                .userId(userId)
                .unpaidAmount(amount)
                .unpaidCount(count)
                .lastOccurredAt(START.withOffsetSameInstant(ZoneOffset.UTC))
                .build();
    }

    private static String hmac(String claims) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(mac.doFinal(claims.getBytes(StandardCharsets.UTF_8)));
    }
}
