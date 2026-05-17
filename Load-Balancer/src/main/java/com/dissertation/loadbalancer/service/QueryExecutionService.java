package com.dissertation.loadbalancer.service;

import com.dissertation.loadbalancer.model.DatabaseServer;
import com.dissertation.loadbalancer.model.Query;
import com.dissertation.loadbalancer.model.QueryResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class QueryExecutionService {

    public QueryResult executeQuery(DatabaseServer server, Query query) {
        QueryResult result = new QueryResult();
        result.setServerName(server.getName());
        result.setQueryId(query.getQueryId());

        long startTime = System.currentTimeMillis();

        try (Connection conn = server.getDataSource().getConnection()) {

            server.getActiveConnections().incrementAndGet();
            log.info("⚡ Executing query on {} (Active: {}, Capacity: {:.1f}%)",
                    server.getName(),
                    server.getCurrentLoad(),
                    server.getCurrentCapacityUtilization() * 100);

            String rawSql = query.getSql().trim();

            // BUG FIX: Multi-statement queries (e.g. "BEGIN; UPDATE ...; COMMIT;")
            // were previously sent as a single string to executeQuery() or executeUpdate(),
            // which JDBC rejects, causing ~30% of queries (all transaction blocks) to fail.
            // We now detect multi-statement SQL and route to a dedicated handler that
            // splits on ";" and executes each statement individually within a transaction.
            if (isMultiStatement(rawSql)) {
                executeMultiStatement(conn, rawSql, result);
            } else {
                executeSingleStatement(conn, rawSql, result);
            }

        } catch (SQLException e) {
            log.error("❌ Query execution failed on {}: {}", server.getName(), e.getMessage());
            result.setSuccess(false);
            result.setErrorMessage(e.getMessage());
            result.setErrorType("SQL_ERROR");
            result.setMessage("Query execution failed: " + e.getMessage());

        } finally {
            server.getActiveConnections().decrementAndGet();

            long executionTime = System.currentTimeMillis() - startTime;
            result.setExecutionTimeMs(executionTime);
            server.recordQuery(executionTime);

            log.info("⏱️ Execution: {}ms | Avg: {:.2f}ms | Balance: ${:.2f}",
                    executionTime,
                    server.getAverageResponseTime(),
                    server.getBalance());
        }

        return result;
    }

    /**
     * A query is multi-statement if it contains more than one non-empty
     * semicolon-delimited segment (ignoring trailing semicolons).
     */
    private boolean isMultiStatement(String sql) {
        String[] parts = sql.split(";");
        long nonEmpty = java.util.Arrays.stream(parts)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .count();
        return nonEmpty > 1;
    }

    /**
     * Execute a block of semicolon-separated statements (BEGIN/UPDATE/COMMIT etc.)
     * as a single JDBC transaction. We:
     *   1. Turn off autocommit so BEGIN/COMMIT in SQL don't conflict with JDBC.
     *   2. Strip explicit BEGIN/COMMIT/ROLLBACK tokens — JDBC manages the transaction.
     *   3. Execute each remaining statement in order.
     *   4. Commit on success, rollback on failure.
     */
    private void executeMultiStatement(Connection conn, String rawSql, QueryResult result)
            throws SQLException {

        conn.setAutoCommit(false);
        log.info("📦 Executing multi-statement block as a single transaction");

        try (Statement stmt = conn.createStatement()) {

            String[] parts = rawSql.split(";");
            int totalAffected = 0;
            List<Map<String, Object>> lastResultSet = null;

            for (String part : parts) {
                String trimmed = part.trim().toUpperCase();

                // Skip bare BEGIN/COMMIT/ROLLBACK — JDBC handles these
                if (trimmed.isEmpty()
                        || trimmed.equals("BEGIN")
                        || trimmed.equals("COMMIT")
                        || trimmed.equals("ROLLBACK")) {
                    continue;
                }

                String originalPart = part.trim();

                if (trimmed.startsWith("SELECT")) {
                    ResultSet rs = stmt.executeQuery(originalPart);
                    lastResultSet = convertResultSetToList(rs);
                    totalAffected += lastResultSet.size();
                } else {
                    totalAffected += stmt.executeUpdate(originalPart);
                }
            }

            conn.commit();

            result.setSuccess(true);
            result.setRowCount(totalAffected);
            if (lastResultSet != null) {
                result.setData(lastResultSet);
            }
            result.setMessage("Transaction executed successfully (" + totalAffected + " rows affected/returned)");
            log.info("✅ Multi-statement transaction committed ({} rows)", totalAffected);

        } catch (SQLException e) {
            conn.rollback();
            log.error("❌ Transaction rolled back: {}", e.getMessage());
            throw e;
        } finally {
            conn.setAutoCommit(true);
        }
    }

    /**
     * Execute a single SELECT or DML statement.
     */
    private void executeSingleStatement(Connection conn, String sql, QueryResult result)
            throws SQLException {

        try (Statement stmt = conn.createStatement()) {
            if (sql.trim().toUpperCase().startsWith("SELECT")) {
                ResultSet rs = stmt.executeQuery(sql);
                List<Map<String, Object>> data = convertResultSetToList(rs);

                result.setSuccess(true);
                result.setData(data);
                result.setRowCount(data.size());
                result.setMessage("Query executed successfully");
                log.info("✅ Query returned {} rows", data.size());
            } else {
                int rowsAffected = stmt.executeUpdate(sql);
                result.setSuccess(true);
                result.setRowCount(rowsAffected);
                result.setMessage(rowsAffected + " row(s) affected");
                log.info("✅ Query affected {} rows", rowsAffected);
            }
        }
    }

    private List<Map<String, Object>> convertResultSetToList(ResultSet rs) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        ResultSetMetaData metaData = rs.getMetaData();
        int columnCount = metaData.getColumnCount();

        while (rs.next()) {
            Map<String, Object> row = new HashMap<>();
            for (int i = 1; i <= columnCount; i++) {
                String columnName = metaData.getColumnName(i);
                Object value = rs.getObject(i);
                if (value != null) {
                    value = convertToSerializableType(value);
                }
                row.put(columnName, value);
            }
            rows.add(row);
        }

        return rows;
    }

    private Object convertToSerializableType(Object value) {
        if (value == null) return null;

        String className = value.getClass().getName();

        if (value instanceof java.sql.Array) {
            try {
                return ((java.sql.Array) value).getArray();
            } catch (SQLException e) {
                return value.toString();
            }
        }

        if (className.startsWith("org.postgresql.util.PGobject")) {
            return value.toString();
        }

        if (value instanceof java.sql.Timestamp
                || value instanceof java.sql.Date
                || value instanceof java.sql.Time) {
            return value.toString();
        }

        if (value instanceof byte[]) {
            return java.util.Base64.getEncoder().encodeToString((byte[]) value);
        }

        if (className.startsWith("org.postgresql")) {
            return value.toString();
        }

        return value;
    }
}