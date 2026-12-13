package com.discountvalidator.http;

import com.discountvalidator.model.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Converts parsed JSON maps into validated domain objects. */
final class Requests {
    private Requests() {
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object o) {
        if (!(o instanceof Map))
            throw bad("Request body must be a JSON object");
        return (Map<String, Object>) o;
    }

    static ApiException bad(String msg) {
        return new ApiException(400, "VALIDATION_ERROR", msg);
    }

    static String str(Map<String, Object> m, String key, boolean required) {
        Object v = m.get(key);
        if (v == null) {
            if (required)
                throw bad("'" + key + "' is required");
            return null;
        }
        String s = v instanceof BigDecimal bd ? bd.stripTrailingZeros().toPlainString() : String.valueOf(v);
        if (s.isBlank()) {
            if (required)
                throw bad("'" + key + "' must not be blank");
            return null;
        }
        return s.trim();
    }

    static BigDecimal dec(Map<String, Object> m, String key, boolean required) {
        Object v = m.get(key);
        if (v == null) {
            if (required)
                throw bad("'" + key + "' is required");
            return null;
        }
        if (v instanceof BigDecimal bd)
            return bd;
        try {
            return new BigDecimal(String.valueOf(v));
        } catch (NumberFormatException e) {
            throw bad("'" + key + "' must be a number");
        }
    }

    static Integer intv(Map<String, Object> m, String key) {
        BigDecimal d = dec(m, key, false);
        if (d == null)
            return null;
        try {
            return d.intValueExact();
        } catch (ArithmeticException e) {
            throw bad("'" + key + "' must be an integer");
        }
    }

    static EvaluationMode mode(Map<String, Object> m) {
        String s = str(m, "mode", false);
        if (s == null)
            return EvaluationMode.FIRST_VALID;
        try {
            return EvaluationMode.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw bad("'mode' must be FIRST_VALID or BEST");
        }
    }

    static boolean bool(Map<String, Object> m, String key, boolean dflt) {
        Object v = m.get(key);
        if (v == null)
            return dflt;
        if (v instanceof Boolean b)
            return b;
        throw bad("'" + key + "' must be true or false");
    }

    static List<String> strings(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null)
            return new ArrayList<>();
        if (!(v instanceof List<?> l))
            throw bad("'" + key + "' must be an array of strings");
        List<String> out = new ArrayList<>();
        for (Object o : l)
            out.add(String.valueOf(o));
        return out;
    }

    static LocalDateTime dateTime(Map<String, Object> m, String key) {
        String s = str(m, key, true);
        try {
            return s.length() <= 10 ? LocalDate.parse(s).atStartOfDay() : LocalDateTime.parse(s.replace(' ', 'T'));
        } catch (DateTimeParseException e) {
            throw bad("'" + key + "' must be an ISO date (2026-12-31) or date-time (2026-12-31T23:59:59)");
        }
    }

    /**
     * Cart: userId, items[{productId,name,price,quantity}], optional subtotal (must
     * match items when given).
     */
    static Cart cart(Map<String, Object> body) {
        String userId = str(body, "userId", true);
        Object rawItems = body.get("items");
        if (!(rawItems instanceof List<?> list) || list.isEmpty())
            throw bad("'items' must be a non-empty array");
        List<CartItem> items = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (Object o : list) {
            Map<String, Object> it = object(o);
            BigDecimal price = dec(it, "price", true);
            Integer qty = intv(it, "quantity");
            if (price.signum() < 0)
                throw bad("item 'price' must not be negative");
            if (qty == null || qty < 1)
                throw bad("item 'quantity' must be >= 1");
            CartItem ci = new CartItem(str(it, "productId", true), str(it, "name", false), price, qty);
            items.add(ci);
            sum = sum.add(ci.lineTotal());
        }
        BigDecimal subtotal = dec(body, "subtotal", false);
        if (subtotal == null)
            subtotal = sum;
        if (subtotal.signum() < 0)
            throw bad("'subtotal' must not be negative");
        if (subtotal.subtract(sum).abs().compareTo(new BigDecimal("0.01")) > 0)
            throw new ApiException(400, "CART_SUBTOTAL_MISMATCH",
                    "subtotal " + subtotal.toPlainString() + " does not match sum of items " + sum.toPlainString());
        return new Cart(userId, items, subtotal);
    }

    static Coupon coupon(Map<String, Object> b) {
        String code = str(b, "code", true).toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9_-]{3,50}"))
            throw bad("'code' must be 3-50 chars of A-Z, 0-9, '_' or '-'");
        DiscountType type;
        try {
            type = DiscountType.valueOf(str(b, "discountType", true).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw bad("'discountType' must be PERCENT or FLAT");
        }
        BigDecimal value = dec(b, "discountValue", true);
        if (value.signum() <= 0)
            throw bad("'discountValue' must be > 0");
        if (type == DiscountType.PERCENT && value.compareTo(BigDecimal.valueOf(100)) > 0)
            throw bad("PERCENT 'discountValue' must be <= 100");
        BigDecimal max = dec(b, "maxDiscountAmount", false);
        if (max != null && max.signum() <= 0)
            throw bad("'maxDiscountAmount' must be > 0");
        BigDecimal min = dec(b, "minOrderAmount", false);
        if (min == null)
            min = BigDecimal.ZERO;
        if (min.signum() < 0)
            throw bad("'minOrderAmount' must not be negative");
        LocalDateTime from = dateTime(b, "validFrom"), to = dateTime(b, "validTo");
        if (!to.isAfter(from))
            throw bad("'validTo' must be after 'validFrom'");
        Integer perUser = intv(b, "perUserLimit");
        if (perUser == null)
            perUser = 1;
        if (perUser < 1)
            throw bad("'perUserLimit' must be >= 1");
        Integer total = intv(b, "totalUsageLimit");
        if (total != null && total < 1)
            throw bad("'totalUsageLimit' must be >= 1");
        Set<String> inc = new LinkedHashSet<>();
        for (String s : strings(b, "incompatibleWith"))
            inc.add(s.trim().toUpperCase(Locale.ROOT));
        return new Coupon(0, code, str(b, "description", false), type, value, max, min, from, to, perUser, total,
                bool(b, "stackable", false), bool(b, "active", true), inc);
    }
}
