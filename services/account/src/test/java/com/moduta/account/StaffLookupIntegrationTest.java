package com.moduta.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.application.staff.StaffActor;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

class StaffLookupIntegrationTest extends StaffIntegrationSupport {
    private static final String LOCAL = "/admin/account/admins";
    private static final String DRIVERS = "/admin/account/drivers";
    private static final String CENTRAL = "/central/account/admins";
    private static final String MASTERS = "/central/account/tenant-masters";
    private static final String OPS = "/ops/account/operators";

    @Autowired
    JsonMapper json;

    private ResultActions read(StaffActor actor, String path) throws Exception {
        return mvc.perform(get(path).with(as(actor)));
    }

    private void hidden(StaffActor actor, String path) throws Exception {
        read(actor, path)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNT_NOT_FOUND"))
                .andExpect(jsonPath("$.data").doesNotHaveJsonPath());
    }

    @Test
    @DisplayName("F-ACC-12·15 D-ACC-88 마지막 담당자 색인은 종료 이력까지 포함하고 현직 중복은 계속 차단한다")
    void latestContactIndexPreservesCurrentUniqueness() {
        assertThat(jdbc.sql("""
                SELECT pg_get_indexdef(indexrelid, 1, true), pg_get_indexdef(indexrelid, 2, true)
                FROM pg_index
                WHERE indrelid='staff_contact'::regclass AND indexrelid='ix_staff_contact_latest'::regclass
                  AND indisvalid AND NOT indisunique AND indpred IS NULL AND indnkeyatts=2
                  AND pg_index_column_has_property(indexrelid, 2, 'desc')
                """)
                        .query((rs, row) -> List.of(rs.getString(1), rs.getString(2)))
                        .single())
                .containsExactly("account_id", "contact_id");

        var master = staff("TENANT_MASTER", "001", "현직담당");
        assertThatThrownBy(() -> contacts.add(master.id(), master.role(), "001", "중복담당", null))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uq_staff_contact_current");
    }

    @Test
    @DisplayName("F-ACC-12 API-ACC-28·29 관할 MASTER만 GENERAL의 상태 버전과 임시 비밀번호 만료 시각을 본다")
    void localAccounts() throws Exception {
        var master = staff("TENANT_MASTER", "001", "관리자");
        var general = staff("TENANT_GENERAL", "001", "일반담당");
        staff("TENANT_GENERAL", "002", "타지역");
        staff("DRIVER", "001", "기사");
        jdbc.sql(
                        "UPDATE account SET is_change_required=true, temporary_expires_at=now()+interval '7 days', state_version=3 WHERE account_id=?")
                .param(general.id())
                .update();

        read(master, LOCAL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].name").value("일반담당"))
                .andExpect(jsonPath("$.data[0].isChangeRequired").value(true))
                .andExpect(jsonPath("$.data[0].issuedAt").value(endsWith("+09:00")))
                .andExpect(jsonPath("$.data[0].stateVersion").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.page.size").value(20));
        read(master, LOCAL + "/" + general.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.stateVersion").value(3))
                .andExpect(jsonPath("$.data.temporaryExpiresAt").isString())
                .andExpect(jsonPath("$.data.temporaryPassword").doesNotHaveJsonPath());
        read(master, LOCAL + "/" + master.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stateVersion").value(nullValue()));
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-12 E1 GENERAL은 본인 지자체 MASTER만 보고 다른 지자체와 GENERAL 상세는 대상 없음이다")
    void localGeneralScope() throws Exception {
        var master = staff("TENANT_MASTER", "001", "관리자");
        var general = staff("TENANT_GENERAL", "001", "일반담당");
        var other = staff("TENANT_MASTER", "002", "타지역");
        read(general, LOCAL + "?tenantId=002")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].accountId").value(master.id()));
        hidden(general, LOCAL + "/" + general.id());
        hidden(master, LOCAL + "/" + other.id());
        hidden(general, LOCAL + "/" + other.id());
    }

    @Test
    @DisplayName("F-ACC-12 API-ACC-44·45 중앙 MASTER의 청구 운영 담당자 조회와 중앙 GENERAL의 지자체 MASTER 조회를 구분한다")
    void centralAccounts() throws Exception {
        var master = staff("CENTRAL_MASTER", null, "중앙관리");
        var general = staff("CENTRAL_GENERAL", null, "중앙일반");
        var billing = staff("BILLING_OPERATOR", null, "청구담당");
        var local = staff("TENANT_MASTER", "001", "서울관리");
        staff("TENANT_MASTER", "002", "대전관리");
        var operator = staff("ACCOUNT_OPERATOR", null, "계정담당");
        read(master, CENTRAL + "?roleCode=BILLING_OPERATOR")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data[0].accountId").value(billing.id()));
        read(master, CENTRAL + "/" + billing.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stateVersion").value(1))
                .andExpect(jsonPath("$.data.amount").doesNotHaveJsonPath());
        read(general, CENTRAL + "?tenantId=001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].accountId").value(local.id()));
        read(general, CENTRAL + "/" + local.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stateVersion").value(nullValue()));
        hidden(general, CENTRAL + "/" + billing.id());
        hidden(master, CENTRAL + "/" + operator.id());
    }

    @Test
    @DisplayName("F-ACC-12 API-ACC-46 준비 대기 중인 MASTER의 표시 정보는 중앙에서 조회하고 미발급·파기된 경우는 구분한다")
    void tenantMasterSummary() throws Exception {
        var central = staff("CENTRAL_GENERAL", null, "중앙일반");
        var master = staff("TENANT_MASTER", "001", "서울관리");
        jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=false WHERE tenant_id='001'")
                .update();
        read(central, MASTERS + "/001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isIssued").value(true))
                .andExpect(jsonPath("$.data.loginId").value("tnt_001_master"))
                .andExpect(jsonPath("$.data.name").value("서울관리"))
                .andExpect(jsonPath("$.data.accountId").value(master.id()))
                .andExpect(jsonPath("$.data.isChangeRequired").doesNotHaveJsonPath());
        read(master, LOCAL).andExpect(status().isForbidden());
        read(master, DRIVERS).andExpect(status().isForbidden());
        read(central, MASTERS + "/002")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isIssued").value(false));
        jdbc.sql("DELETE FROM staff_contact WHERE account_id=?")
                .param(master.id())
                .update();
        read(central, MASTERS + "/001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isIssued").value(false))
                .andExpect(jsonPath("$.data.accountId").value(nullValue()));
    }

    @Test
    @DisplayName("F-ACC-12 API-ACC-66·67 ROOT는 account 운영 담당자의 계정만 조회하며 배정 건은 보지 않는다")
    void operators() throws Exception {
        var root = staff("ROOT", null, "운영");
        var operator = staff("ACCOUNT_OPERATOR", null, "운영담당");
        var billing = staff("BILLING_OPERATOR", null, "청구담당");
        read(root, OPS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].accountId").value(operator.id()));
        read(root, OPS + "/" + operator.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stateVersion").value(1))
                .andExpect(jsonPath("$.data.tenantId").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.manualCheckId").doesNotHaveJsonPath());
        hidden(root, OPS + "/" + billing.id());
        read(billing, OPS).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("F-ACC-15 API-ACC-34 이름 부분 일치로 걸러진 기사만 최신순으로 페이지를 나누고 감사에는 개인 정보를 넣지 않는다")
    void driverSearch() throws Exception {
        var master = staff("TENANT_MASTER", "001", "담당자");
        var older = staff("DRIVER", "001", "김서울");
        var newer = staff("DRIVER", "001", "문서울");
        staff("DRIVER", "001", "이부산");
        staff("DRIVER", "002", "박서울");
        var first = mvc.perform(get(DRIVERS)
                        .param("name", "서울")
                        .param("size", "1")
                        .param("loginId", "drv_001_")
                        .with(as(master)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].driverId").value(newer.id()))
                .andExpect(jsonPath("$.data[0].phone").value("01012345678"))
                .andExpect(jsonPath("$.page.size").value(1))
                .andReturn()
                .getResponse();
        String cursor = json.readTree(first.getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
        mvc.perform(get(DRIVERS)
                        .param("name", "서울")
                        .param("size", "1")
                        .param("loginId", "drv_001_")
                        .param("cursor", cursor)
                        .with(as(master)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].driverId").value(older.id()))
                .andExpect(jsonPath("$.page.nextCursor").value(nullValue()));
        mvc.perform(get(DRIVERS).param("cursor", cursor).with(as(master)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        var audits = jdbc.sql(
                        "SELECT payload::text FROM outbox_event WHERE event_type='EV-ACC-06' AND payload->>'action'='STAFF_LOOKUP' AND payload->>'actorId'=?")
                .param(master.id())
                .query(String.class)
                .list();
        assertThat(audits).hasSize(2).allSatisfy(a -> assertThat(a).doesNotContain("서울", "01012345678", "drv_001_"));
    }

    @Test
    @DisplayName("F-ACC-15 E1 관할 밖 기사는 상세와 중지 결과 모두 대상 없음이다")
    void driverOutsideScope() throws Exception {
        var master = staff("TENANT_MASTER", "001", "담당자");
        var other = staff("DRIVER", "002", "다른기사");
        hidden(master, DRIVERS + "/" + other.id());
        hidden(master, DRIVERS + "/" + other.id() + "/stop-result");
        hidden(master, DRIVERS + "/" + master.id());
    }

    private String stop(StaffActor driver, String status, String reject, Integer count) {
        String request = id();
        jdbc.sql("""
            INSERT INTO driver_stop_request(stop_id,tenant_id,driver_id,actor_id,status,reason,result_reason,
              load_count,first_deadline,check_count)
            VALUES(?,?,?,?,?,'현장 확인 요청',?,?,now()+interval '3 seconds',2)
            """)
                .params(request, driver.tenantId(), driver.id(), id(), status)
                .param(reject)
                .param(count)
                .update();
        return request;
    }

    @Test
    @DisplayName("F-ACC-15 API-ACC-35·36 중지 이력이 없으면 null, 거절 원복이면 사유와 적재 수량을 반환한다")
    void noStopAndRestored() throws Exception {
        var master = staff("TENANT_MASTER", "001", "담당자");
        var driver = staff("DRIVER", "001", "기사");
        String path = DRIVERS + "/" + driver.id();
        read(master, path)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastStopRequest").value(nullValue()));
        read(master, path + "/stop-result")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(nullValue()));
        String id = stop(driver, "RESTORED", "LOADED", 3);
        read(master, path + "/stop-result")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stopRequestId").value(id))
                .andExpect(jsonPath("$.data.rejectReason").value("LOADED"))
                .andExpect(jsonPath("$.data.loadCount").value(3))
                .andExpect(jsonPath("$.data.phone").doesNotHaveJsonPath());
    }

    @Test
    @DisplayName("F-ACC-15 API-ACC-35·36 처리 중인 요청을 재확인하지 않고 현재 중지를 만든 번호만 준다")
    void currentStop() throws Exception {
        var master = staff("TENANT_MASTER", "001", "담당자");
        var driver = staff("DRIVER", "001", "기사");
        String path = DRIVERS + "/" + driver.id();
        stop(driver, "RESTORED", "ON_DUTY", null);
        String request = stop(driver, "PENDING", null, null);
        jdbc.sql("UPDATE account SET status='STOPPING' WHERE account_id=?")
                .param(driver.id())
                .update();
        read(master, path + "/stop-result")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.stopRequestId").value(request));
        assertThat(jdbc.sql("SELECT check_count FROM driver_stop_request WHERE stop_id=?")
                        .param(request)
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        jdbc.sql("UPDATE driver_stop_request SET status='CONFIRMED' WHERE stop_id=?")
                .param(request)
                .update();
        jdbc.sql("UPDATE account SET status='STOPPED',stop_reason='ADMIN' WHERE account_id=?")
                .param(driver.id())
                .update();
        read(master, path)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentStopRequestId").value(request))
                .andExpect(jsonPath("$.data.lastStopRequest.stopRequestId").value(request))
                .andExpect(jsonPath("$.data.lastStopRequest.stopReason").value("ADMIN"));
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-ACC-12·15 목록 상태, 크기, 커서, 지자체 및 역할 필터 형식 오류는 400으로 답한다")
    void invalidFilter() throws Exception {
        var master = staff("CENTRAL_MASTER", null, "관리자");
        for (String filter : List.of(
                "size=101",
                "size=0",
                "size=bad",
                "status=STOPPING",
                "tenantId=000",
                "roleCode=ROOT",
                "cursor=invalid")) {
            read(master, CENTRAL + "?" + filter)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        }
        read(master, MASTERS + "/01")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        read(master, CENTRAL + "/" + "a".repeat(36)).andExpect(status().isBadRequest());
        var local = staff("TENANT_MASTER", "001", "관리자");
        read(local, LOCAL + "?status=STOPPING")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        read(local, DRIVERS + "?status=FIRST_LOGIN").andExpect(status().isBadRequest());
    }
}
