package dev.pramanquant.json;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void writesObjectsInOrderWithExactRupees() {
        String s = Json.obj().put("name", "A\"B\\c\nd").put("qty", 12L).put("price", Money.of("498.5"))
                .put("rate", new BigDecimal("0.00307")).put("day", LocalDate.of(2026, 10, 6)).put("ok", true)
                .put("none", null).put("list", List.of(1, 2)).toString();
        assertThat(s).isEqualTo("{\"name\":\"A\\\"B\\\\c\\nd\",\"qty\":12,\"price\":498.50,\"rate\":0.00307,"
                + "\"day\":\"2026-10-06\",\"ok\":true,\"none\":null,\"list\":[1,2]}");
    }

    @Test
    void doublesAreFiniteOrNull() {
        assertThat(Json.write(List.of(1.5, Double.NaN, Double.POSITIVE_INFINITY))).isEqualTo("[1.5,null,null]");
    }

    @Test
    void htmlCharactersAreEscapedSoTextCannotBreakOutOfAPage() {
        assertThat(Json.write("<script>&")).isEqualTo("\"\\u003cscript\\u003e\\u0026\"");
    }

    @Test
    void mapsNestedObjectsAndRawJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("a", Json.arr().add("x").add(Json.obj().put("b", 1)));
        m.put("raw", new Json.Raw("{\"k\":[true]}"));
        assertThat(Json.write(m)).isEqualTo("{\"a\":[\"x\",{\"b\":1}],\"raw\":{\"k\":[true]}}");
    }
}
