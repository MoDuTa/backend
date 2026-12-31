package com.moduta.policy.application.operating;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-POL-16 지자체 변경 반영과 정기 대조. 이름은 종료 여부와 무관하게 정보 변경 번호로만 비교한다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantInfo {
    private final JdbcClient jdbc;

    public record Info(String tenantId, String tenantName, long infoChangeNo) {
        public Info {
            if (tenantId == null
                    || !tenantId.matches("(?!000)[0-9]{3}")
                    || tenantName == null
                    || tenantName.isBlank()
                    || tenantName.indexOf(0) >= 0
                    || infoChangeNo < 1
                    || infoChangeNo > 9007199254740991L) throw new IllegalArgumentException("지자체 기본 정보 오류");
        }
    }

    @Transactional
    public void execute(Info info) {
        jdbc.sql("""
                INSERT INTO tenant_snapshot AS s (tenant_id,tenant_name,info_change_no)
                VALUES (?,?,?)
                ON CONFLICT (tenant_id) DO UPDATE
                   SET tenant_name=excluded.tenant_name,info_change_no=excluded.info_change_no
                 WHERE s.info_change_no IS NULL OR s.info_change_no < excluded.info_change_no
                """)
                .params(info.tenantId(), info.tenantName(), info.infoChangeNo())
                .update();
    }
}
