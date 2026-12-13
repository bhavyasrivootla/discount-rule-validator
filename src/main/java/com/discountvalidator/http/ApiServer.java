package com.discountvalidator.http;

import com.discountvalidator.model.*;
import com.discountvalidator.service.CouponService;
import com.discountvalidator.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Executors;

/** REST layer built on the JDK's built-in com.sun.net.httpserver. */
public final class ApiServer {
    private final CouponService service;
    private final HttpServer server;

    public ApiServer(CouponService service, int port) throws IOException {
        this.service = service;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newFixedThreadPool(16));
    }

    public void start() {
        server.start();
    }

    private void handle(HttpExchange ex) throws IOException {
        String p = ex.getRequestURI().getPath();
        if (ex.getRequestMethod().equalsIgnoreCase("GET") && (p.equals("/") || p.equals("/index.html"))) {
            try (java.io.InputStream in = ApiServer.class.getResourceAsStream("/static/index.html")) {
                byte[] page = in == null ? "UI not found".getBytes(StandardCharsets.UTF_8) : in.readAllBytes();
                ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                ex.sendResponseHeaders(in == null ? 404 : 200, page.length);
                ex.getResponseBody().write(page);
            }
            ex.close();
            return;
        }
        int status;
        Object body;
        try {
            Object[] r = route(ex.getRequestMethod().toUpperCase(), ex.getRequestURI().getPath(), ex);
            status = (Integer) r[0];
            body = r[1];
        } catch (ApiException e) {
            status = e.status();
            body = error(e.code(), e.getMessage());
        } catch (IllegalArgumentException e) {
            status = 400;
            body = error("BAD_REQUEST", e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            status = 500;
            body = error("INTERNAL_ERROR", "Unexpected server error");
        }
        byte[] bytes = Json.write(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
        System.out.println(ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + " -> " + status);
    }

    private Object[] route(String method, String path, HttpExchange ex) throws IOException {
        if (path.length() > 1 && path.endsWith("/"))
            path = path.substring(0, path.length() - 1);
        String[] seg = path.split("/"); // "", "api", "coupons", ...

        if (path.equals("/health") && method.equals("GET"))
            return ok(Map.of("status", "UP"));

        if (path.equals("/api/coupons/validate")) {
            requireMethod(method, "POST");
            return ok(validate(ex));
        }
        if (path.equals("/api/coupons/apply")) {
            requireMethod(method, "POST");
            return ok(apply(ex));
        }

        if (path.equals("/api/coupons")) {
            if (method.equals("POST")) {
                Coupon c = service.createCoupon(Requests.coupon(Requests.object(Json.parse(readBody(ex)))));
                return new Object[] { 201, couponJson(c) };
            }
            requireMethod(method, "GET");
            List<Object> list = new ArrayList<>();
            for (Coupon c : service.listCoupons())
                list.add(couponJson(c));
            return ok(list);
        }
        if (seg.length == 4 && seg[1].equals("api") && seg[2].equals("coupons")) {
            String code = decode(seg[3]);
            if (method.equals("GET"))
                return ok(couponJson(service.getCoupon(code)));
            if (method.equals("DELETE")) { // soft delete: coupon is deactivated, history is kept
                service.deactivateCoupon(code);
                return ok(Map.of("code", code.toUpperCase(), "active", false));
            }
            throw new ApiException(405, "METHOD_NOT_ALLOWED", "Use GET or DELETE");
        }
        if (seg.length == 5 && seg[1].equals("api") && seg[2].equals("users") && seg[4].equals("redemptions")) {
            requireMethod(method, "GET");
            List<Object> list = new ArrayList<>();
            for (Redemption r : service.redemptionsOf(decode(seg[3])))
                list.add(redemptionJson(r));
            return ok(list);
        }
        throw new ApiException(404, "NOT_FOUND", "No route for " + method + " " + path);
    }

    // ------------------------------------------------------------------ handlers
    private Object validate(HttpExchange ex) throws IOException {
        Map<String, Object> b = Requests.object(Json.parse(readBody(ex)));
        Cart cart = Requests.cart(b);
        EvaluationMode mode = Requests.mode(b);
        return resultJson(service.validate(cart, Requests.strings(b, "couponCodes"), mode), null, mode);
    }

    private Object apply(HttpExchange ex) throws IOException {
        Map<String, Object> b = Requests.object(Json.parse(readBody(ex)));
        Cart cart = Requests.cart(b);
        String orderId = Requests.str(b, "orderId", true);
        EvaluationMode mode = Requests.mode(b);
        return resultJson(service.apply(cart, Requests.strings(b, "couponCodes"), orderId, mode), orderId, mode);
    }

    // ------------------------------------------------------------------ JSON
    // mapping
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

    // ------------------------------------------------------------------ utils
    private static Object[] ok(Object body) {
        return new Object[] { 200, body };
    }

    private static void requireMethod(String actual, String expected) {
        if (!actual.equals(expected))
            throw new ApiException(405, "METHOD_NOT_ALLOWED", "Use " + expected);
    }

    private static Map<String, Object> error(String code, String message) {
        return Map.of("error", Map.of("code", code, "message", String.valueOf(message)));
    }

    private static String readBody(HttpExchange ex) throws IOException {
        return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }
}
