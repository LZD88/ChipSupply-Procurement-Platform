package com.chipsupply.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import lombok.RequiredArgsConstructor;
import java.util.Map;

/** Called inside the same transaction as the recovery mutation; failures roll back both. */
@Component @RequiredArgsConstructor
public class RecoveryAudit {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public void append(String actor,String action,String key,long revision,Map<String,?> detail) {
        try {
            jdbc.update("INSERT INTO procurement_recovery_audit(actor,action,resource_key,revision,detail_json,created_at) VALUES(?,?,?,?,?,UTC_TIMESTAMP(6))",
                    actor,action,key,revision,json.writeValueAsString(detail));
        }catch(com.fasterxml.jackson.core.JsonProcessingException error){throw new IllegalArgumentException("处理记录无法序列化",error);}
    }
}
