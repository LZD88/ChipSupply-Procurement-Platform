package com.chipsupply.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.chipsupply.dto.InventoryWithPart.LocationBalance;
import com.chipsupply.entity.Inventory;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 库存 Mapper 接口
 */
@Mapper
public interface InventoryMapper extends BaseMapper<Inventory> {

    String WARNING_LEVEL = "GREATEST(COALESCE(i.safety_stock,0),COALESCE(p.stock_warning_value,0))";
    String ACTIVE_STOCK = " FROM inventory i JOIN part p ON p.id=i.part_id WHERE i.deleted=0 AND p.deleted=0";

    @Select("SELECT i.*" + ACTIVE_STOCK + " AND i.current_quantity < " + WARNING_LEVEL
            + " ORDER BY i.current_quantity, i.id")
    List<Inventory> selectWarnings();

    record StockSummary(long total, long warning, long zeroStock) {}

    @Select("SELECT COUNT(*) AS total, COUNT(CASE WHEN i.current_quantity < " + WARNING_LEVEL
            + " THEN 1 END) AS warning, COUNT(CASE WHEN i.current_quantity=0 THEN 1 END) AS zeroStock"
            + ACTIVE_STOCK)
    StockSummary stockSummary();

    /** 单条 SQL 完成首次建账或累加入库，唯一键竞争也不会丢失增量。 */
    @Insert("""
            INSERT INTO inventory(part_id, current_quantity, safety_stock, last_inbound_time,
                                  warehouse_location, version, deleted, create_time, update_time)
            VALUES(#{partId}, #{quantity}, #{safetyStock}, NOW(), '待核实库位', 0, 0, NOW(), NOW())
            ON DUPLICATE KEY UPDATE
                current_quantity = current_quantity + VALUES(current_quantity),
                version = version + 1,
                last_inbound_time = NOW(),
                update_time = NOW()
            """)
    int atomicInbound(@Param("partId") Long partId,
                      @Param("quantity") Integer quantity,
                      @Param("safetyStock") Integer safetyStock);

    @Select("SELECT current_quantity FROM inventory WHERE part_id=#{partId} AND deleted=0 FOR UPDATE")
    Integer lockQuantity(Long partId);

    @Insert("""
            INSERT INTO inventory_location(part_id,warehouse_location,current_quantity)
            SELECT #{partId},'待核实库位',#{quantity}
            WHERE #{quantity}>0 AND NOT EXISTS (SELECT 1 FROM inventory_location WHERE part_id=#{partId})
            """)
    int backfillLocation(@Param("partId") Long partId, @Param("quantity") int quantity);

    @Insert("""
            INSERT INTO inventory_location(part_id,warehouse_location,current_quantity)
            VALUES (#{partId},#{location},#{quantity})
            ON DUPLICATE KEY UPDATE current_quantity=current_quantity+VALUES(current_quantity)
            """)
    int addLocationStock(@Param("partId") Long partId, @Param("location") String location,
                         @Param("quantity") int quantity);

    @Update("""
            UPDATE inventory_location SET current_quantity=current_quantity-#{quantity}
            WHERE part_id=#{partId} AND warehouse_location=#{location} AND current_quantity>=#{quantity}
            """)
    int removeLocationStock(@Param("partId") Long partId, @Param("location") String location,
                            @Param("quantity") int quantity);

    @Select("""
            SELECT warehouse_location FROM inventory_location
            WHERE part_id=#{partId} AND current_quantity>0 LIMIT 2 FOR UPDATE
            """)
    List<String> lockOutboundLocations(Long partId);

    @Select("""
            SELECT l.warehouse_location AS warehouseLocation, l.current_quantity AS quantity
            FROM inventory_location l JOIN inventory i ON i.part_id=l.part_id
            WHERE l.part_id=#{partId} AND i.deleted=0 AND l.current_quantity>0
            UNION ALL
            SELECT '待核实库位', i.current_quantity FROM inventory i
            WHERE i.part_id=#{partId} AND i.deleted=0 AND i.current_quantity>0
              AND NOT EXISTS (SELECT 1 FROM inventory_location l WHERE l.part_id=i.part_id)
            ORDER BY warehouseLocation
            """)
    List<LocationBalance> locations(Long partId);

    @Update("""
            UPDATE inventory SET warehouse_location=(
                SELECT CASE WHEN COUNT(*)=1 THEN MIN(warehouse_location)
                            WHEN COUNT(*)>1 THEN '多个库位' ELSE '—' END
                FROM inventory_location WHERE part_id=#{partId} AND current_quantity>0
            ) WHERE part_id=#{partId}
            """)
    int refreshLocationSummary(Long partId);

    /** 条件扣减避免并发超卖，库存永远不会因本操作降为负数。 */
    @Update("""
            UPDATE inventory
               SET current_quantity = current_quantity - #{quantity},
                   version = version + 1,
                   last_outbound_time = NOW(),
                   update_time = NOW()
             WHERE part_id = #{partId}
               AND deleted = 0
               AND current_quantity >= #{quantity}
            """)
    int atomicOutbound(@Param("partId") Long partId, @Param("quantity") Integer quantity);

}
