package com.moduta.bike.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.bike.domain.*;
import com.moduta.common.testsupport.IntegrationTest;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@IntegrationTest
@SpringBootTest
class RestrictionIntegrationTest {
    @Autowired
    BikeRestrictions ops;

    @Autowired
    BikeWriteRepository repo;

    @Autowired
    ApplyRestriction restrict;

    String center = "", intake = "", no = "", actor = "";

    @BeforeEach
    void setup() {
        center = ops.id();
        intake = ops.id();
        actor = ops.id();
        var bike = repo.insert(ops.id(), ops.region(), BikeType.STANDARD, actor, ops.id());
        no = bike.bikeNo();
        ops.db
                .sql(
                        "insert into maintenance_center(center_id,center_name,address,latitude,longitude) values(?,?,'서울',37,127)")
                .params(center, center)
                .update();
        ops.db
                .sql("insert into repair_task(intake_id,bike_id,center_id,received_at) values(?,?,?,now())")
                .params(intake, bike.bikeId(), center)
                .update();
    }

    void assign(String type, int seq) {
        restrict.execute(ops.json
                .createObjectNode()
                .put("bikeNo", no)
                .put("reasonType", type)
                .put("action", "SET")
                .put("setSeq", seq)
                .put("occurredAt", ops.changes.now().toString()));
    }

    @Test
    @DisplayName("같거나 더 작은 순번은 자전거 버전을 올리지 않는다")
    void ordering() {
        assign("FIELD_FAULT", 2);
        assign("FIELD_FAULT", 1);
        assign("FIELD_FAULT", 2);
        assertThat(ops.db
                        .sql("select bike_version from bike where bike_no=?")
                        .param(no)
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("단말 확인 해제와 늦은 지정이 섞여도 점검 사유를 지우지 않는다")
    void clearDevice() {
        assign("LTE_FAULT", 1);
        assign("FIELD_FAULT", 1);
        var clear = ops.json
                .createObjectNode()
                .put("bikeNo", no)
                .put("reasonType", "LTE_FAULT")
                .put("action", "CLEAR")
                .put("setSeq", 2)
                .put("occurredAt", ops.changes.now().toString());
        restrict.execute(clear);
        assign("LTE_FAULT", 1);
        assertThat(ops.db
                        .sql("select operation_status from bike where bike_no=?")
                        .param(no)
                        .query(String.class)
                        .single())
                .isEqualTo("INSPECTION");
        assertThat(ops.db
                        .sql("select count(*) from bike_reason where reason_state='ACTIVE'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }
}
