package com.moduta.billing.domain.member;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 회원 행. 청구 기록이 없던 회원은 행이 없다. */
public interface MemberRepository extends Repository<Member, String>, MemberRepositoryCustom {

    Optional<Member> findById(String userId);

    /** 회원의 청구 상태를 바꾸기 전에 잡는다. 행이 없으면 먼저 {@link #insertIfAbsent}로 만든다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Member m WHERE m.userId = :userId")
    Optional<Member> findByIdForUpdate(String userId);
}
