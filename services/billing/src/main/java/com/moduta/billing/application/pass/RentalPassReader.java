package com.moduta.billing.application.pass;

import com.moduta.billing.domain.UnprocessableEventException;
import com.moduta.billing.domain.pass.PassOwner;
import com.moduta.billing.domain.pass.PassRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** rental이 보낸 대여의 이용권 주인을 찾는다. 번호, 이용권, 회원의 지자체가 어긋나면 다른 회원의 이용권을 바꿀 수 있으므로 반영하지 않는다. */
@Component
@RequiredArgsConstructor
public class RentalPassReader {

    private final PassRepository passes;

    /**
     * 회원 행을 잡기 전에 부른다. 이용권의 주인은 발급한 뒤 바뀌지 않는다.
     *
     * @param tenantId 이벤트 봉투의 지자체 번호
     * @param numbers 앞 3자리가 지자체 번호인 대여 번호와 대여 요청 번호
     * @param userId 이벤트의 회원 번호. 탈퇴 확정으로 비어 있으면 null
     * @throws UnprocessableEventException 이용권이 없거나 지자체나 회원이 다를 때
     */
    public PassOwner requireOwner(String tenantId, List<String> numbers, String passId, @Nullable String userId) {
        for (String number : numbers) {
            if (!number.startsWith(tenantId + "-")) {
                throw new UnprocessableEventException("봉투와 번호의 지자체가 다릅니다: " + number);
            }
        }
        PassOwner owner = passes.findOwner(passId)
                .orElseThrow(() -> new UnprocessableEventException("대여에 쓴 이용권이 없습니다: " + passId));
        if (!owner.tenantId().equals(tenantId) || (userId != null && !userId.equals(owner.userId()))) {
            throw new UnprocessableEventException("이용권의 지자체나 회원이 대여와 다릅니다: " + passId);
        }
        return owner;
    }
}
