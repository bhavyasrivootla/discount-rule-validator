package com.discountvalidator.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonTest {
    @Test
    void parsesObjectsArraysAndNumbers() {
        Map<?, ?> m = (Map<?, ?>) Json.parse("{\"a\":[1,2.5,\"x\"],\"b\":{\"c\":null,\"d\":true}}");
        assertEquals(List.of(new BigDecimal("1"), new BigDecimal("2.5"), "x"), m.get("a"));
        assertEquals(Boolean.TRUE, ((Map<?, ?>) m.get("b")).get("d"));
    }

    @Test
    void handlesEscapes() {
        assertEquals("line1\nA\"", ((Map<?, ?>) Json.parse("{\"k\":\"line1\\n\\u0041\\\"\"}")).get("k"));
    }

    @Test
    void writesAndEscapes() {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("a", new BigDecimal("1.50"));
        m.put("b", "x\"y");
        assertEquals("{\"a\":1.50,\"b\":\"x\\\"y\"}", Json.write(m));
    }

    @Test
    void rejectsBadJson() {
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{bad"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":1} extra"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse(""));
    }
}
