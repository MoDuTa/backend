package com.moduta.rental.regional.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.internal.mapper.InternalMigratedRentalApiMapperImpl;
import com.moduta.rental.regional.application.migration.FindMigrationResults;
import com.moduta.rental.regional.application.migration.SaveMigratedRental;
import com.moduta.rental.regional.application.migration.dto.MigrationResult;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalCommand;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.domain.migration.MigrationHeldField;
import com.moduta.rental.regional.domain.migration.MigrationOutcome;
import com.moduta.rental.regional.domain.migration.MigrationRejectReason;
import com.moduta.rental.regional.domain.rental.EndReason;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(InternalMigratedRentalController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalMigratedRentalApiMapperImpl.class})
class InternalMigratedRentalControllerTest {

    private static final String SAVE = "/internal/rental/migrated-rentals";
    private static final String FIND = "/internal/rental/migrated-rentals/result-queries";

    /** API 명세서 3.17의 요청 예시 */
    private static final String BODY = """
            {"reflectRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632601","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","tenantId":"001","legacyOrgId":"SEOUL_BIKE","legacyRentalId":"R-2025-000871","bikeNo":"001-000123","rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","startedAt":"2025-11-02T09:00:00+09:00","endedAt":"2025-11-02T09:40:00+09:00","endReason":"RETURNED","legacyFee":1000,"legacyFeeUnit":"KRW"}""";

    /** API 명세서 3.17의 응답 예시 */
    private static final String SAVED = """
            {"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","tenantId":"001","legacyOrgId":"SEOUL_BIKE",
             "legacyRentalId":"R-2025-000871","bikeNo":"001-000123",
             "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
             "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
             "startedAt":"2025-11-02T09:00:00+09:00","endedAt":"2025-11-02T09:40:00+09:00","endReason":"RETURNED",
             "legacyFee":1000,"legacyFeeUnit":"KRW","savedAt":"2026-12-19T02:00:00+09:00"}""";

    private static final MigratedRental RENTAL = MigratedRental.builder()
            .historyId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632610")
            .userId("0193d4e7-1da0-7fa4-a501-f4c7b1632040")
            .legacyOrgId("SEOUL_BIKE")
            .legacyRentalId("R-2025-000871")
            .bikeNo("001-000123")
            .rentStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632101")
            .returnStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632102")
            .startedAt(OffsetDateTime.parse("2025-11-02T00:00:00Z"))
            .endedAt(OffsetDateTime.parse("2025-11-02T00:40:00Z"))
            .endReason(EndReason.RETURNED)
            .legacyFee(1000)
            .legacyFeeUnit("KRW")
            .contentHash("hash")
            .savedAt(OffsetDateTime.parse("2026-12-18T17:00:00Z"))
            .build();

    @Autowired
    MockMvc mvc;

    @MockitoBean
    SaveMigratedRental saveMigratedRental;

    @MockitoBean
    FindMigrationResults findMigrationResults;

    @Test
    @DisplayName("API-RNT-44 요청을 기능에 넘기고 저장한 값을 명세의 필드와 한국 시각으로 답한다")
    void answersSaved() throws Exception {
        when(saveMigratedRental.execute(any()))
                .thenReturn(new SaveMigratedRentalResult(
                        "0193d4e7-1da0-7fa4-a501-f4c7b1632601", MigrationOutcome.SAVED, null, null, RENTAL));

        send(ServiceModule.INTEGRATION, SAVE, BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"reflectRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632601","outcome":"SAVED",
                         "rejectReason":null,"heldFields":null,
                         "historyId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632610","saved":%s}}
                        """.formatted(SAVED), JsonCompareMode.STRICT));

        ArgumentCaptor<SaveMigratedRentalCommand> captor = ArgumentCaptor.captor();
        verify(saveMigratedRental).execute(captor.capture());
        SaveMigratedRentalCommand command = captor.getValue();
        assertThat(command.getReflectRequestId()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632601");
        assertThat(command)
                .usingRecursiveComparison()
                .ignoringFields("reflectRequestId", "startedAt", "endedAt")
                .isEqualTo(SaveMigratedRentalCommand.builder()
                        .userId(RENTAL.getUserId())
                        .legacyOrgId(RENTAL.getLegacyOrgId())
                        .legacyRentalId(RENTAL.getLegacyRentalId())
                        .bikeNo(RENTAL.getBikeNo())
                        .rentStationId(RENTAL.getRentStationId())
                        .returnStationId(RENTAL.getReturnStationId())
                        .endReason(RENTAL.getEndReason())
                        .legacyFee(RENTAL.getLegacyFee())
                        .legacyFeeUnit(RENTAL.getLegacyFeeUnit())
                        .build());
        assertThat(command.getStartedAt()).isAtSameInstantAs(RENTAL.getStartedAt());
        assertThat(command.getEndedAt()).isAtSameInstantAs(RENTAL.getEndedAt());
    }

    @Test
    @DisplayName("API-RNT-44 보류와 거절은 저장한 값 없이 항목과 사유를 200으로 답한다")
    void answersHeldAndRejected() throws Exception {
        when(saveMigratedRental.execute(any()))
                .thenReturn(new SaveMigratedRentalResult(
                        "Q1",
                        MigrationOutcome.HELD,
                        null,
                        List.of(MigrationHeldField.BIKE, MigrationHeldField.RETURN_STATION),
                        null))
                .thenReturn(new SaveMigratedRentalResult(
                        "Q1", MigrationOutcome.REJECTED, MigrationRejectReason.WITHDRAWN, null, null));

        send(ServiceModule.INTEGRATION, SAVE, BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"reflectRequestId":"Q1","outcome":"HELD","rejectReason":null,
                         "heldFields":["BIKE","RETURN_STATION"],"historyId":null,"saved":null}}
                        """, JsonCompareMode.STRICT));
        send(ServiceModule.INTEGRATION, SAVE, BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"reflectRequestId":"Q1","outcome":"REJECTED","rejectReason":"WITHDRAWN",
                         "heldFields":null,"historyId":null,"saved":null}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-RNT-35 E1 내용이 다르면 409로 답한다")
    void answersConflict() throws Exception {
        when(saveMigratedRental.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT));

        send(ServiceModule.INTEGRATION, SAVE, BODY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RNT_REQUEST_CONFLICT"));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "\"legacyFeeUnit\":\"KRW\"|\"legacyFeeUnit\":\"POINT\"",
                "\"legacyFeeUnit\":\"KRW\"|\"legacyFeeUnit\":null",
                "\"legacyFee\":1000|\"legacyFee\":null",
                "\"legacyFee\":1000|\"legacyFee\":-1",
                "\"legacyOrgId\":\"SEOUL_BIKE\"|\"legacyOrgId\":\"seoul-bike\"",
                "\"endReason\":\"RETURNED\"|\"endReason\":\"LOST\"",
                "\"endedAt\":\"2025-11-02T09:40:00+09:00\"|\"endedAt\":\"2025-11-02T08:59:59+09:00\"",
                "\"bikeNo\":\"001-000123\"|\"bikeNo\":\"000123\"",
                "\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632040\"|\"userId\":\"U1\"",
                "\"reflectRequestId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632601\"|\"reflectRequestId\":null"
            })
    @DisplayName("F-RNT-35 1단계 형식이 틀리면 400이고 기능을 부르지 않는다")
    void rejectsInvalidBody(String valid, String invalid) throws Exception {
        assertThat(BODY).contains(valid);

        assertInvalid(BODY.replace(valid, invalid));
    }

    @Test
    @DisplayName("D-RNT-166 기존 대여 번호는 80자까지 받는다")
    void limitsLegacyRentalId() throws Exception {
        assertInvalid(BODY.replace("R-2025-000871", "R".repeat(81)));

        when(saveMigratedRental.execute(any()))
                .thenReturn(new SaveMigratedRentalResult("Q1", MigrationOutcome.SAVED, null, null, RENTAL));
        send(ServiceModule.INTEGRATION, SAVE, BODY.replace("R-2025-000871", "R".repeat(80)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("API-RNT-45 번호마다 결과를 명세의 필드로 답한다")
    void answersResults() throws Exception {
        when(findMigrationResults.execute(List.of("Q1", "Q2", "Q3", "Q4")))
                .thenReturn(List.of(
                        new MigrationResult("Q1", MigrationOutcome.SAVED, null, null, RENTAL),
                        new MigrationResult("Q2", MigrationOutcome.LINKED, null, "Q1", RENTAL),
                        new MigrationResult(
                                "Q3", MigrationOutcome.REJECTED, MigrationRejectReason.WITHDRAWN, null, null),
                        new MigrationResult("Q4", MigrationOutcome.NONE, null, null, null)));

        send(ServiceModule.INTEGRATION, FIND, """
                        {"tenantId":"001","reflectRequestIds":["Q1","Q2","Q3","Q4"]}""")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"items":[
                         {"reflectRequestId":"Q1","outcome":"SAVED","rejectReason":null,
                          "historyId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632610","firstReflectRequestId":null,
                          "saved":%1$s},
                         {"reflectRequestId":"Q2","outcome":"LINKED","rejectReason":null,
                          "historyId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632610","firstReflectRequestId":"Q1",
                          "saved":%1$s},
                         {"reflectRequestId":"Q3","outcome":"REJECTED","rejectReason":"WITHDRAWN","historyId":null,
                          "firstReflectRequestId":null,"saved":null},
                         {"reflectRequestId":"Q4","outcome":"NONE","rejectReason":null,"historyId":null,
                          "firstReflectRequestId":null,"saved":null}]}}
                        """.formatted(SAVED), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-45 번호가 너무 많으면 형식 오류와 다른 코드로, 번호가 없으면 형식 오류로 답한다")
    void rejectsWrongItemCount() throws Exception {
        when(findMigrationResults.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_TOO_MANY_ITEMS));

        send(ServiceModule.TENANT, FIND, "{\"tenantId\":\"001\",\"reflectRequestIds\":[\"Q1\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_TOO_MANY_ITEMS"));
        for (String ids : List.of("[]", "null", "[\"\"]", "[null]")) {
            send(ServiceModule.TENANT, FIND, "{\"tenantId\":\"001\",\"reflectRequestIds\":%s}".formatted(ids))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {SAVE, FIND})
    @DisplayName("F-RNT-35 E2 본문의 지자체가 이 지역이 아니면 403이다")
    void rejectsOtherTenant(String path) throws Exception {
        String body = path.equals(SAVE)
                ? BODY.replace("\"tenantId\":\"001\"", "\"tenantId\":\"002\"")
                : "{\"tenantId\":\"002\",\"reflectRequestIds\":[\"Q1\"]}";

        send(ServiceModule.INTEGRATION, path, body)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_TENANT_MISMATCH"));
        verifyNoInteractions(saveMigratedRental, findMigrationResults);
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"TENANT", "BILLING"})
    @DisplayName("API 명세서 1.2 저장은 integration만 부르고, 결과 조회는 tenant까지 부른다")
    void limitsCallers(ServiceModule caller) throws Exception {
        send(caller, SAVE, BODY)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));

        when(findMigrationResults.execute(any())).thenReturn(List.of());
        send(caller, FIND, "{\"tenantId\":\"001\",\"reflectRequestIds\":[\"Q1\"]}")
                .andExpect(caller == ServiceModule.TENANT ? status().isOk() : status().isForbidden());
    }

    private void assertInvalid(String body) throws Exception {
        send(ServiceModule.INTEGRATION, SAVE, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(saveMigratedRental);
    }

    private ResultActions send(ServiceModule caller, String path, String body) throws Exception {
        return mvc.perform(post(path)
                .with(
                        caller == ServiceModule.INTEGRATION
                                ? TrustedRequests.fromService(caller, TestNumbers.SEOUL)
                                : TrustedRequests.fromService(caller).tenant(TestNumbers.SEOUL))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
