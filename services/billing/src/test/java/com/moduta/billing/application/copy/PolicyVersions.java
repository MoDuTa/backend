package com.moduta.billing.application.copy;

import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicySnapshot;
import com.moduta.billing.domain.copy.PolicyVersion;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 정책 사본 시험이 쓰는 값 */
final class PolicyVersions {

    private PolicyVersions() {}

    /** 상품이 1일권 하나인 버전. 값의 구분은 가격으로 한다. */
    static PolicyVersion version(String versionId, long changeNo, OffsetDateTime effectiveAt, int price) {
        return version(versionId, changeNo, effectiveAt, List.of(product("DAY", price)));
    }

    static PolicyVersion version(
            String versionId, long changeNo, OffsetDateTime effectiveAt, List<PassProduct> products) {
        return PolicyVersion.of(versionId, changeNo, effectiveAt, 7, "NONE", products);
    }

    static PassProduct product(String productCode, int price) {
        return PassProduct.of(productCode, productCode + " 이용권", price, 60, 1, "SELLING");
    }

    static PolicySnapshot snapshot(long lastChangeNo, @Nullable PolicyVersion current, PolicyVersion... planned) {
        return new PolicySnapshot(lastChangeNo, current, List.of(planned));
    }
}
