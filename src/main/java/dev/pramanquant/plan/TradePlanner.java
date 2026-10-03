package dev.pramanquant.plan;

import dev.pramanquant.config.PlanProperties;
import dev.pramanquant.market.History;
import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The roadmap's plan: entry range = close +/- band x ATR; stop one tick (5 paise) below the swing low, kept
 * between the minimum and maximum ATR distance from the close; target = close + reward/risk x stop distance.
 * Rounding always goes against us: the stop rounds down, the target and the bottom of the entry range round up,
 * the top of the entry range rounds down.
 */
public final class TradePlanner implements Planner {

    private static final BigDecimal TICK = new BigDecimal("0.05");

    private final PlanProperties props;

    public TradePlanner(PlanProperties props) {
        this.props = props;
    }

    @Override
    public PlanResult plan(History h, Horizon horizon, String rule, Integer holdingDays) {
        PlanProperties.Rules r = horizon == Horizon.SWING ? props.swing() : props.longTerm();
        if (!h.tradedToday()) {
            return PlanResult.noTrade("did not trade on the signal day");
        }
        int needed = Math.max(props.atrDays() + 1, r.swingLowDays());
        if (h.size() < needed) {
            return PlanResult.noTrade("not enough history (" + h.size() + " of " + needed + " days)");
        }
        double atrValue = h.atr(props.atrDays());
        double swingLow = h.lowestLow(r.swingLowDays());
        if (!(atrValue > 0) || !(swingLow > 0)) {
            return PlanResult.noTrade("no price range to plan with");
        }
        BigDecimal close = h.lastClose();
        BigDecimal atr = BigDecimal.valueOf(atrValue);
        BigDecimal minDist = atr.multiply(r.stopMinAtr());
        BigDecimal maxDist = atr.multiply(r.stopMaxAtr());
        BigDecimal dist = close.subtract(BigDecimal.valueOf(swingLow).subtract(TICK));
        dist = dist.max(minDist).min(maxDist);
        BigDecimal stop = close.subtract(dist).setScale(2, RoundingMode.FLOOR);
        if (stop.signum() <= 0) {
            return PlanResult.noTrade("stop would be at or below zero");
        }
        BigDecimal target = close.add(close.subtract(stop).multiply(r.rewardRisk())).setScale(2, RoundingMode.CEILING);
        BigDecimal band = atr.multiply(r.entryBandAtr());
        BigDecimal entryLow = close.subtract(band).setScale(2, RoundingMode.CEILING);
        BigDecimal entryHigh = close.add(band).setScale(2, RoundingMode.FLOOR);
        if (entryLow.compareTo(entryHigh) > 0) {  // a band under one paisa
            entryLow = close;
            entryHigh = close;
        }
        if (entryLow.compareTo(stop) <= 0) {
            return PlanResult.noTrade("entry range reaches the stop");
        }
        int days = holdingDays != null ? holdingDays : r.maxHoldingDays();
        return PlanResult.of(new TradePlan(h.symbol(), horizon, rule, h.date(h.last()), Money.of(close),
                Money.of(entryLow), Money.of(entryHigh), Money.of(stop), Money.of(target), days,
                atr.setScale(4, RoundingMode.HALF_UP)));
    }
}
