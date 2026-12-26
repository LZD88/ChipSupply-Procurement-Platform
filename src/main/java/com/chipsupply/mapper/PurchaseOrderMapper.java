package com.chipsupply.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.chipsupply.entity.PurchaseOrder;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 采购订单 Mapper 接口
 */
@Mapper
public interface PurchaseOrderMapper extends BaseMapper<PurchaseOrder> {

    @Select("""
            SELECT DATE_FORMAT(order_time, '%Y-%m') AS month,
                   COUNT(*) AS orderCount, COALESCE(SUM(total_amount), 0) AS totalAmount
              FROM purchase_order
             WHERE deleted = 0 AND order_time >= #{start} AND order_time < #{endExclusive}
             GROUP BY DATE_FORMAT(order_time, '%Y-%m')
             ORDER BY month
            """)
    List<Map<String, Object>> selectMonthlyTrend(@Param("start") LocalDateTime start,
                                                 @Param("endExclusive") LocalDateTime endExclusive);

    @Select("SELECT * FROM purchase_order WHERE id=#{id} AND deleted=0 FOR UPDATE")
    PurchaseOrder lockById(@Param("id") Long id);

    /**
     * 物理删除订单（绕过 @TableLogic 软删除，直接从数据库删除）
     */
    @Delete("DELETE FROM purchase_order WHERE id = #{id}")
    int physicalDeleteById(@Param("id") Long id);

    /** 以旧状态为并发条件执行流转，防止两个审批请求相互覆盖。 */
    @Update("""
            <script>
            UPDATE purchase_order
               SET status = #{targetStatus}, update_time = NOW()
               <if test='targetStatus == 4'>, actual_delivery_date = COALESCE(actual_delivery_date, CURDATE())</if>
             WHERE id = #{id} AND status = #{currentStatus} AND deleted = 0
            </script>
            """)
    int transitionStatus(@Param("id") Long id,
                         @Param("currentStatus") Integer currentStatus,
                         @Param("targetStatus") Integer targetStatus);
}
