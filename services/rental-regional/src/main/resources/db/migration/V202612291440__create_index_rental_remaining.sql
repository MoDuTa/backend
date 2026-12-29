SET LOCAL lock_timeout = '5s';

-- F-RNT-29. 정리 전 남은 대여 수. 조건이 RemainingRentalRepository의 rental 조건을 포함해야 색인을 쓴다.
CREATE INDEX ix_rental_remaining ON rental (rental_id)
    WHERE status <> 'ENDED' OR fee_revision = 0 OR end_reason = 'THEFT_CONVERTED';
