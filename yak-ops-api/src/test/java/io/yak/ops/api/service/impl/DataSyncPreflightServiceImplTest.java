package io.yak.ops.api.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import io.yak.ops.api.service.DataSourceCatalogService;
import io.yak.ops.api.vo.DataSyncPreflightVO;
import io.yak.ops.api.vo.DataSyncPreflightVO.TargetStatus;
import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.dao.entity.User;
import io.yak.ops.plugin.datasource.api.catalog.CatalogObject;
import io.yak.ops.plugin.datasource.api.catalog.CatalogObjectType;
import io.yak.ops.plugin.datasource.api.catalog.CatalogPath;

import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.JsonNode;

@ExtendWith(MockitoExtension.class)
class DataSyncPreflightServiceImplTest {

    private static final long PROJECT_CODE = 1001L;

    @Mock
    private DataSourceCatalogService dataSourceCatalogService;

    @InjectMocks
    private DataSyncPreflightServiceImpl preflightService;

    @Test
    void existingTargetTableProducesOverwriteWarning() {
        when(dataSourceCatalogService.getObject(any(), eq(PROJECT_CODE), eq(2), any(CatalogPath.class)))
                .thenReturn(new CatalogObject("orders", CatalogObjectType.TABLE, null,
                        new CatalogPath(null, "dst_db", null, "orders", CatalogObjectType.TABLE),
                        true, Collections.emptyList()));

        DataSyncPreflightVO result = preflightService.check(new User(), PROJECT_CODE, parameters("jdbc", "dst_db.orders"));

        assertTrue(result.getErrors().isEmpty());
        assertEquals(1, result.getWarnings().size());
        assertEquals("TARGET_TABLE_EXISTS", result.getWarnings().get(0).getCode());
        assertEquals(TargetStatus.EXISTING, result.getTargets().get(0).getStatus());
        assertTrue(result.getTargets().get(0).isOverwriteRisk());
        assertTrue(result.getTargets().get(0).getExists());
    }

    @Test
    void missingTargetTableWithAutoCreateProducesWarning() {
        when(dataSourceCatalogService.getObject(any(), eq(PROJECT_CODE), eq(2), any(CatalogPath.class)))
                .thenReturn(null);

        DataSyncPreflightVO result = preflightService.check(new User(), PROJECT_CODE, parameters("jdbc", "dst_db.orders"));

        assertTrue(result.getErrors().isEmpty());
        assertEquals("TARGET_TABLE_MISSING", result.getWarnings().get(0).getCode());
        assertEquals(TargetStatus.MISSING, result.getTargets().get(0).getStatus());
        assertFalse(result.getTargets().get(0).isOverwriteRisk());
        assertTrue(result.getTargets().get(0).isAutoCreateSupported());
    }

    @Test
    void missingTargetTableWithoutAutoCreateIsAnError() {
        when(dataSourceCatalogService.getObject(any(), eq(PROJECT_CODE), eq(2), any(CatalogPath.class)))
                .thenReturn(null);

        DataSyncPreflightVO result = preflightService.check(new User(), PROJECT_CODE,
                parameters("custom", "dst_db.orders"));

        assertEquals(1, result.getErrors().size());
        assertEquals("TARGET_TABLE_MISSING", result.getErrors().get(0).getCode());
        assertEquals(TargetStatus.MISSING, result.getTargets().get(0).getStatus());
        assertFalse(result.getTargets().get(0).isAutoCreateSupported());
    }

    @Test
    void catalogFailureProducesUnknownWarning() {
        when(dataSourceCatalogService.getObject(any(), eq(PROJECT_CODE), eq(2), any(CatalogPath.class)))
                .thenThrow(new IllegalStateException("connection refused"));

        DataSyncPreflightVO result = preflightService.check(new User(), PROJECT_CODE, parameters("jdbc", "dst_db.orders"));

        assertTrue(result.getErrors().isEmpty());
        assertEquals("TARGET_TABLE_UNKNOWN", result.getWarnings().get(0).getCode());
        assertEquals(TargetStatus.UNKNOWN, result.getTargets().get(0).getStatus());
    }

    private static JsonNode parameters(String sinkType, String sinkTable) {
        String json = "{\"definition\":{"
                + "\"source\":{\"type\":\"mysql\",\"datasource-id\":\"1\",\"tables\":\"src_db.orders\"},"
                + "\"sink\":{\"type\":\"" + sinkType + "\",\"datasource-id\":\"2\"},"
                + "\"route\":[{\"source-table\":\"src_db.orders\",\"sink-table\":\"" + sinkTable + "\"}]"
                + "}}";
        return JSONUtils.parseObject(json);
    }
}
