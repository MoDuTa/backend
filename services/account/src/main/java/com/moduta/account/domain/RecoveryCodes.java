package com.moduta.account.domain;

import com.moduta.common.core.number.BusinessNumbers;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-ACC-01 시민 전화번호 회원가입, F-ACC-33 시민 계정 복구, F-ACC-34 복구 코드 재발급. 원문은 발급한 호출자에게만 돌려준다. */
@Repository
@RequiredArgsConstructor
public class RecoveryCodes {
    private final JdbcClient jdbc;
    private final PersonalData data;
    private final BusinessNumbers numbers;

    public String issue(String id) {
        String code = data.randomToken(24), codeId = numbers.next();
        long version = data.version("recovery");
        jdbc.sql("INSERT INTO recovery_code(code_id,account_id,code_hash,code_hash_version) VALUES (?,?,?,?)")
                .params(codeId, id, data.digest("recovery", version, id, codeId, code), version)
                .update();
        return code;
    }

    public void use(String account) {
        if (jdbc.sql("""
            UPDATE recovery_code SET code_hash=NULL,code_hash_version=NULL,used_at=clock_timestamp()
             WHERE account_id=? AND code_hash IS NOT NULL
            """).param(account).update() != 1) throw AccountError.ACC_CODE_NOT_VERIFIED.failure();
    }

    public void revoke(String account) {
        jdbc.sql("""
            UPDATE recovery_code SET code_hash=NULL,code_hash_version=NULL,revoked_at=clock_timestamp()
             WHERE account_id=? AND code_hash IS NOT NULL
            """).param(account).update();
    }
}
