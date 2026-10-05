package dev.pramanquant.paper;

import dev.pramanquant.money.Money;
import dev.pramanquant.strategy.StrategyCatalog.Variant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/** A paper account: one rule variant, its capital and broker, fixed when the account is opened. */
record PaperAccount(String name, String family, String variant, String params, Money capital, String broker,
        LocalDate startDate, String codeVersion) {

    /** "hold=60.0;surprise=5.0": how the variant's parameters are stored. */
    static String params(Variant v) {
        return v.params().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining(";"));
    }

    /** The account's rule variant, rebuilt from what was stored when it was opened. */
    Variant ruleVariant() {
        Map<String, Double> p = new LinkedHashMap<>();
        for (String kv : params.split(";")) {
            String[] x = kv.split("=");
            p.put(x[0], Double.valueOf(x[1]));
        }
        return new Variant(family, p);
    }
}
