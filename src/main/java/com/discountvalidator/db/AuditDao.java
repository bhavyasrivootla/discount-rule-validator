package com.discountvalidator.db;

import com.discountvalidator.model.CouponDecision;
import com.discountvalidator.model.EvaluationMode;
import com.discountvalidator.model.ValidationResult;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.*;

/** Audit trail: one row per checkout attempt, accepted or rejected. */
public final class AuditDao {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public void insert(Connection c, String orderId, String userId, EvaluationMode mode,
                       List<String> codes, ValidationResult r) throws SQLException {
        List<Map<String, Object>> decisions = new ArrayList<>();
        for (CouponDecision d : r.decisions()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", d.code());
            m.put("applied", d.applied());
            m.put("discount", d.discount());
            m.put("reasonCode", d.reasonCode());
            m.put("message", d.message());
            decisions.add(m);
        }
        String json;
        try {
            json = MAPPER.writeValueAsString(decisions);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot serialise audit decisions", e);
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO decision_audit (order_id, user_id, eval_mode, requested_codes, subtotal, "
                        + "total_discount, final_amount, any_applied, decisions_json, created_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, orderId);
            ps.setString(2, userId);
            ps.setString(3, String.valueOf(mode));
            ps.setString(4, String.join(",", codes));
            ps.setBigDecimal(5, r.subtotal());
            ps.setBigDecimal(6, r.totalDiscount());
            ps.setBigDecimal(7, r.finalAmount());
            ps.setBoolean(8, r.anyApplied());
            ps.setString(9, json);
            ps.setObject(10, LocalDateTime.now());
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> findByOrder(Connection c, String orderId) throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, order_id, user_id, eval_mode, requested_codes, subtotal, total_discount, "
                        + "final_amount, any_applied, decisions_json, created_at "
                        + "FROM decision_audit WHERE order_id = ? ORDER BY id")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong(1));
                    m.put("orderId", rs.getString(2));
                    m.put("userId", rs.getString(3));
                    m.put("mode", rs.getString(4));
                    m.put("requestedCodes", Arrays.asList(rs.getString(5).split(",")));
                    m.put("subtotal", rs.getBigDecimal(6));
                    m.put("totalDiscount", rs.getBigDecimal(7));
                    m.put("finalAmount", rs.getBigDecimal(8));
                    m.put("redeemed", rs.getBoolean(9));
                    try {
                        m.put("coupons", MAPPER.readValue(rs.getString(10), Object.class));
                    } catch (Exception e) {
                        throw new IllegalStateException("Cannot read audit decisions", e);
                    }
                    m.put("createdAt", rs.getObject(11, LocalDateTime.class));
                    out.add(m);
                }
            }
        }
        return out;
    }
}