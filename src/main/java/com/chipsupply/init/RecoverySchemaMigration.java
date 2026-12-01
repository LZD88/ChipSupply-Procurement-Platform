package com.chipsupply.init;

import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Map;

/** Add columns to older Outbox installations without modifying event payloads. */
public final class RecoverySchemaMigration {
    private RecoverySchemaMigration() {}
    public static void ensure(JdbcTemplate jdbc) {
        Map.of("lease_token","char(32) DEFAULT NULL","lease_until","datetime(6) DEFAULT NULL",
                "delivery_revision","bigint NOT NULL DEFAULT 0").forEach((name,definition)->{
            Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='outbox_event' AND column_name=?",Integer.class,name);
            if(count!=null&&count==0)jdbc.execute("ALTER TABLE outbox_event ADD COLUMN "+name+" "+definition);
        });
    }
}
