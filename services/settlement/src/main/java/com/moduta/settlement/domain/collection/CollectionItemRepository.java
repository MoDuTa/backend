package com.moduta.settlement.domain.collection;

import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.SplitAmount;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 반영한 수납 항목(ERD 3.3). 항목마다 한 행이다(기본 키). */
@Repository
@RequiredArgsConstructor
public class CollectionItemRepository {

    private final JdbcClient jdbc;

    /**
     * 같은 원 항목의 수납과 환불을 차례로 처리하게 한다(D-SET-16). 아직 없는 수납은 행으로 잠글 수 없어 번호로 잠근다. 트랜잭션이 끝나면 풀린다.
     *
     * <p>합계를 바꾸기 전에 한 번만 부르고, 항목이 여럿이면 모두 넘긴다(D-SET-22). 합계를 바꾼 뒤에 잠그면 그 항목의 환불과 서로 기다릴 수 있다.
     */
    public void lockOrigins(Collection<String> paymentItemIds) {
        for (String paymentItemId : new TreeSet<>(paymentItemIds)) {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:paymentItemId, 0))")
                    .param("paymentItemId", paymentItemId)
                    .query()
                    .singleRow();
        }
    }

    public Optional<CollectionItem> find(String paymentItemId) {
        return jdbc.sql("SELECT * FROM collection_item WHERE payment_item_id = :paymentItemId")
                .param("paymentItemId", paymentItemId)
                .query((rs, row) -> toItem(rs))
                .optional();
    }

    /** 이 번호들 가운데 반영한 수납. 정산월과 관계없이 찾는다. */
    public List<CollectionItem> findAll(Collection<String> paymentItemIds) {
        return jdbc.sql("SELECT * FROM collection_item WHERE payment_item_id = ANY(:paymentItemIds)")
                .param("paymentItemIds", paymentItemIds.toArray(String[]::new))
                .query((rs, row) -> toItem(rs))
                .list();
    }

    /** 그 지자체·정산월에 반영한 수납의 번호. 번호 순서다. */
    public List<String> findIds(String tenantId, LocalDate month) {
        return jdbc.sql("""
                SELECT payment_item_id FROM collection_item
                WHERE tenant_id = :tenantId AND settlement_month = :month
                ORDER BY payment_item_id
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .query(String.class)
                .list();
    }

    /** 월 정산을 먼저 바꾼 트랜잭션에서 넣는다. */
    public void insert(CollectionItem item) {
        jdbc.sql("""
                INSERT INTO collection_item
                    (payment_item_id, payment_id, tenant_id, item_type, closed_at, settlement_month, amount,
                     card_amount, mileage_amount, source)
                VALUES (:paymentItemId, :paymentId, :tenantId, :itemType, :closedAt, :month, :total, :card, :mileage,
                        :source)
                """)
                .param("paymentItemId", item.paymentItemId())
                .param("paymentId", item.paymentId())
                .param("tenantId", item.tenantId())
                .param("itemType", item.itemType().name())
                .param("closedAt", item.closedAt())
                .param("month", item.settlementMonth())
                .param("total", item.amount().total())
                .param("card", item.amount().card())
                .param("mileage", item.amount().mileage())
                .param("source", item.source().name())
                .update();
    }

    /** 환불 누계를 올린다. 원 금액을 넘으면 0 */
    public int addRefundIfWithinLimit(String paymentItemId, SplitAmount refund) {
        return jdbc.sql("""
                UPDATE collection_item
                SET refunded_card_amount = refunded_card_amount + :card,
                    refunded_mileage_amount = refunded_mileage_amount + :mileage
                WHERE payment_item_id = :paymentItemId AND refunded_card_amount + :card <= card_amount
                  AND refunded_mileage_amount + :mileage <= mileage_amount
                """)
                .param("paymentItemId", paymentItemId)
                .param("card", refund.card())
                .param("mileage", refund.mileage())
                .update();
    }

    private static CollectionItem toItem(ResultSet rs) throws SQLException {
        return new CollectionItem(
                rs.getString("payment_item_id"),
                rs.getString("payment_id"),
                rs.getString("tenant_id"),
                ItemType.valueOf(rs.getString("item_type")),
                rs.getObject("closed_at", OffsetDateTime.class),
                new SplitAmount(rs.getInt("amount"), rs.getInt("card_amount"), rs.getInt("mileage_amount")),
                rs.getInt("refunded_card_amount"),
                rs.getInt("refunded_mileage_amount"),
                RecordSource.valueOf(rs.getString("source")));
    }
}
