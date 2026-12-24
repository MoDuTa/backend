package com.moduta.account.api.mapper;

import com.moduta.account.api.dto.StaffIssue.*;
import com.moduta.account.application.staff.IssueAdmin;
import com.moduta.account.application.staff.IssueDriver;
import com.moduta.account.application.staff.dto.IssueStaffResult;
import org.mapstruct.*;

/** F-ACC-11 관리자 계정 발급, F-ACC-14 배송기사 계정 발급 */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface StaffIssueApiMapper {
    @Mapping(target = "roleCode", constant = "CENTRAL_MASTER")
    @Mapping(target = "issueRequestId", ignore = true)
    IssueAdmin.Command master(MasterRequest request);

    @Mapping(target = "roleCode", constant = "TENANT_GENERAL")
    IssueAdmin.Command general(NumberedRequest request);

    @Mapping(target = "roleCode", constant = "ACCOUNT_OPERATOR")
    IssueAdmin.Command operator(NumberedRequest request);

    IssueAdmin.Command central(CentralRequest request);

    IssueDriver.Command driver(DriverRequest request);

    // 중앙 MASTER는 기존 결과를 돌려주지 않으므로 새 자격이 있는 성공 응답만 허용한다.
    @Mapping(
            target = "temporaryPassword",
            expression = "java(java.util.Objects.requireNonNull(result.getTemporaryPassword()))")
    @Mapping(
            target = "temporaryExpiresAt",
            expression = "java(java.util.Objects.requireNonNull(result.getTemporaryExpiresAt()))")
    MasterResponse masterResponse(IssueStaffResult result);

    AdminResponse adminResponse(IssueStaffResult result);

    CentralResponse centralResponse(IssueStaffResult result);

    @Mapping(target = "driverId", source = "accountId")
    DriverResponse driverResponse(IssueStaffResult result);
}
