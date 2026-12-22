package com.discountvalidator.http;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.discountvalidator.model.ApiException;
import com.discountvalidator.model.Cart;
import com.discountvalidator.model.Coupon;
import com.discountvalidator.model.CouponDecision;
import com.discountvalidator.model.EvaluationMode;
import com.discountvalidator.model.Redemption;
import com.discountvalidator.model.ValidationResult;
import com.discountvalidator.service.CouponService;
import com.discountvalidator.util.Json;

@RestController
public class CouponController {
    private final CouponService service;

    public CouponController(CouponService service) {
        this.service = service;
    }

    @GetMapping("/health")
    public Object health() {
        return Map.of("status", "UP");
    }

    @PostMapping("/api/coupons/validate")
    public Object validate(@RequestBody String body) {
        Map<String, Object> b = Requests.object(Json.parse(body));
        Cart cart = Requests.cart(b);
        EvaluationMode mode = Requests.mode(b);
        return resultJson(service.validate(cart, Requests.strings(b, "couponCodes"), mode), null, mode);
    }

    @PostMapping("/api/coupons/apply")
    public Object apply(@RequestBody String body) {
        Map<String, Object> b = Requests.object(Json.parse(body));
        Cart cart = Requests.cart(b);
        String orderId = Requests.str(b, "orderId", true);
        EvaluationMode mode = Requests.mode(b);
        return resultJson(service.apply(cart, Requests.strings(b, "couponCodes"), orderId, mode), orderId, mode);
    }

    @PostMapping("/api/coupons")
    public ResponseEntity<Object> create(@RequestBody String body) {
        Coupon c = service.createCoupon(Requests.coupon(Requests.object(Json.parse(body))));
        return ResponseEntity.status(201).body(couponJson(c));
    }

    @GetMapping("/api/coupons")
    public Object list() {
        List<Object> list = new ArrayList<>();
        for (Coupon c : service.listCoupons())
            list.add(couponJson(c));
        return list;
    }

    @GetMapping("/api/coupons/{code}")
    public Object get(@PathVariable String code) {
        return couponJson(service.getCoupon(code));
    }

    @DeleteMapping("/api/coupons/{code}")
    public Object deactivate(@PathVariable String code) {
        service.deactivateCoupon(code);
        return Map.of("code", code.toUpperCase(), "active", false);
    }

    @GetMapping("/api/users/{userId}/redemptions")
    public Object redemptions(@PathVariable String userId) {
        List<Object> list = new ArrayList<>();
        for (Redemption r : service.redemptionsOf(userId))
            list.add(redemptionJson(r));
        return list;
    }

    @GetMapping("/api/audit/{orderId}")
    public Object audit(@PathVariable String orderId) {
        List<Map<String, Object>> rows = service.auditOf(orderId);
        if (rows.isEmpty())
            throw new ApiException(404, "AUDIT_NOT_FOUND", "No audit record for order " + orderId);
        return rows;
    }

    private static Map<String, Object> resultJson(ValidationResult r, String orderId, EvaluationMode mode) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", r.userId());
        m.put("mode", mode);
        if (orderId != null) {
            m.put("orderId", orderId);
            m.put("redeemed", r.anyApplied());
        }
        m.put("subtotal", r.subtotal());
        m.put("totalDiscount", r.totalDiscount());
        m.put("finalAmount", r.finalAmount());
        m.put("allCouponsValid", r.allApplied());
        List<Object> list = new ArrayList<>();
        for (CouponDecision d : r.decisions()) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("code", d.code());
            x.put("valid", d.applied());
            x.put("discount", d.discount());
            x.put("reasonCode", d.reasonCode());
            x.put("message", d.message());
            list.add(x);
        }
        m.put("coupons", list);
        return m;
    }

    private static Map<String, Object> couponJson(Coupon c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", c.code());
        m.put("description", c.description());
        m.put("discountType", c.type());
        m.put("discountValue", c.value());
        m.put("maxDiscountAmount", c.maxDiscount());
        m.put("minOrderAmount", c.minOrderAmount());
        m.put("validFrom", c.validFrom());
        m.put("validTo", c.validTo());
        m.put("perUserLimit", c.perUserLimit());
        m.put("totalUsageLimit", c.totalUsageLimit());
        m.put("stackable", c.stackable());
        m.put("active", c.active());
        m.put("incompatibleWith", new TreeSet<>(c.incompatibleWith()));
        return m;
    }

    private static Map<String, Object> redemptionJson(Redemption r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.id());
        m.put("couponCode", r.couponCode());
        m.put("userId", r.userId());
        m.put("orderId", r.orderId());
        m.put("discountAmount", r.discountAmount());
        m.put("cartSubtotal", r.cartSubtotal());
        m.put("redeemedAt", r.redeemedAt());
        return m;
    }
}
