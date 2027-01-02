package com.moduta.prediction;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.prediction.application.port.EventBacklogPort;
import com.moduta.prediction.application.port.ExportStoragePort;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.application.port.PredictionApiPort;
import com.moduta.prediction.application.port.StationNumberPort;
import com.moduta.prediction.application.port.StationPort;
import com.moduta.prediction.application.port.TenantPort;
import com.moduta.prediction.application.port.WaitPort;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 입력 수집, 사본, 예측 갱신의 시험. 바깥과 기다리기만 가짜로 바꾸고 DB는 진짜를 쓴다. 시계는 시험마다 처음 시각으로 되돌린다. */
@IntegrationTest
@SpringBootTest
@Import({PredictionTestConfig.class, RefreshScenario.class})
@ExtendWith(PredictionTestConfig.ClockReset.class)
@MockitoBean(
        types = {
            StationPort.class,
            TenantPort.class,
            FieldOpsPort.class,
            PredictionApiPort.class,
            EventBacklogPort.class,
            WaitPort.class,
            StationNumberPort.class,
            ExportStoragePort.class
        })
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface PredictionTest {}
