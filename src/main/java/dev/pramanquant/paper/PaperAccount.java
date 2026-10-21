package dev.pramanquant.paper;

import dev.pramanquant.money.Money;
import dev.pramanquant.strategy.StrategyCatalog.Variant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * A paper account: one rule variant, its capital and broker, fixed when the account is opened.
 *
 * @param riskVersion 0: per-trade limits only, no portfolio brakes (accounts opened before the brakes existed);
 *     otherwise the risk.yaml version whose brakes and market filters the account uses
 */
record PaperAccount(String name, String family, String variant, String params, Money capital, String broker,
        LocalDate startDate, String codeVersion, int riskVersion) {

    PaperAccount(String name, String family, String variant, String params, Money capital, String broker,
            LocalDate startDate, String codeVersion) {
        this(name, family, variant, params, capital, broker, startDate, codeVersion, 0);
    }

    boolean brakes() {
        return riskVersion > 0;
    }

    /** The portfolio rules in plain words. */
    String riskRules() {
        return brakes() ? "portfolio brakes and market filters on (risk rules version " + riskVersion + ")"
                : "per-trade limits only, no portfolio brakes (the rules it was opened with)";
    }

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
