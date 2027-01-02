package io.yak.ops.mining.api.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Verifies dialect-specific DDL type mapping and auto-create capability checks. */
class MiningSqlUtilsTest {

    @Test
    void mapsLogicalTypesForSupportedDialects() {
        assertEquals("INT", MiningSqlUtils.sqlTypeForColumn("MYSQL", "INTEGER"));
        assertEquals("BIGINT", MiningSqlUtils.sqlTypeForColumn("DORIS", "LONG"));
        assertEquals("DOUBLE", MiningSqlUtils.sqlTypeForColumn("STARROCKS", "DOUBLE"));
        assertEquals("VARCHAR(4000)", MiningSqlUtils.sqlTypeForColumn("MYSQL", "STRING"));
        assertEquals("DOUBLE PRECISION", MiningSqlUtils.sqlTypeForColumn("POSTGRESQL", "DOUBLE"));
        assertEquals("TEXT", MiningSqlUtils.sqlTypeForColumn("POSTGRESQL", "STRING"));
        assertEquals("NUMBER(1)", MiningSqlUtils.sqlTypeForColumn("ORACLE", "BOOLEAN"));
        assertEquals("BIT", MiningSqlUtils.sqlTypeForColumn("SQLSERVER", "BOOLEAN"));
        assertEquals("NVARCHAR(4000)", MiningSqlUtils.sqlTypeForColumn("SQLSERVER", "STRING"));
        assertEquals("BOOLEAN", MiningSqlUtils.sqlTypeForColumn("H2", "BOOLEAN"));
    }

    @Test
    void reportsAutoCreateSupportByDialect() {
        assertTrue(MiningSqlUtils.supportsAutoCreate("MYSQL"));
        assertTrue(MiningSqlUtils.supportsAutoCreate("postgresql"));
        assertTrue(MiningSqlUtils.supportsAutoCreate("H2"));
        assertTrue(MiningSqlUtils.supportsAutoCreate("DORIS"));
        assertTrue(MiningSqlUtils.supportsAutoCreate("STARROCKS"));
        assertFalse(MiningSqlUtils.supportsAutoCreate("HIVE"));
        assertFalse(MiningSqlUtils.supportsAutoCreate("CLICKHOUSE"));
        assertFalse(MiningSqlUtils.supportsAutoCreate(null));
    }
}
