package com.chipsupply.init;

import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Map;

/** Additive, repeatable indexes; no business rows are rewritten. */
public final class AnalyticsIndexMigration {
    private AnalyticsIndexMigration() {}
    public static final Map<String,String[]> INDEXES=Map.of(
        "ix_analytics_order_window",new String[]{"purchase_order","deleted,status,order_time,id"},
        "ix_analytics_outbound_history",new String[]{"business_event","event_type,aggregate_type,aggregate_id,status,occurred_at"});
    public static void ensure(JdbcTemplate jdbc) {
        INDEXES.forEach((name,spec)->{
            Integer exists=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name=? AND index_name=?",Integer.class,spec[0],name);
            if(exists!=null&&exists==0)jdbc.execute("CREATE INDEX "+name+" ON "+spec[0]+"("+spec[1]+")");
        });
    }
}
