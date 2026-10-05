package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.market.MarketData;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlanner;
import dev.pramanquant.risk.PositionSizer;
import dev.pramanquant.strategy.BreakoutStrategy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The daily picks are exactly what the engine would buy at the next open, and asking for them changes nothing else. */
class NextSessionOrdersTest {

    static BacktestEngine engine(MarketData data) {
        return new BacktestEngine(data, new BreakoutStrategy(), new TradePlanner(EngineInvariantsTest.PLANS),
                new PositionSizer(EngineInvariantsTest.MODERATE, PositionSizerTestRates.UPSTOX),
                PositionSizerTestRates.UPSTOX, new EngineRules(new BigDecimal("1"), 20));
    }

    @Test
    void tonightsOrdersAreTomorrowsPurchases() {
        int checkedOrders = 0;
        int matchedPurchases = 0;
        for (long seed = 1; seed <= 3; seed++) {
            MarketData data = EngineInvariantsTest.randomMarket(seed);
            LocalDate start = LocalDate.of(2018, 1, 1);
            for (int end = 150; end < 650; end += 7) {
                LocalDate d = data.calendar().day(end);
                LocalDate next = data.calendar().day(end + 1);
                BacktestSettings s = new BacktestSettings(start, d, Money.of("500000"));
                BacktestResult plain = engine(data).run(s);
                BacktestResult withOrders = engine(data).run(s, true);
                // Deciding on the last day changes no trade and no equity point
                assertThat(withOrders.trades()).isEqualTo(plain.trades());
                assertThat(withOrders.equity()).isEqualTo(plain.equity());
                assertThat(plain.nextSession()).isEmpty();
                // Every purchase made at the next open from day d's decisions was among the orders, same quantity
                BacktestResult tomorrow = engine(data).run(new BacktestSettings(start, next, Money.of("500000")));
                List<Trade> bought = tomorrow.trades().stream()
                        .filter(t -> t.entryDate().equals(next) && t.plan().signalDate().equals(d)).toList();
                for (Trade t : bought) {
                    assertThat(withOrders.nextSession()).anySatisfy(o -> {
                        assertThat(o.plan().symbol()).isEqualTo(t.symbol());
                        assertThat(o.quantity()).isEqualTo(t.entryQuantity());
                    });
                }
                checkedOrders += withOrders.nextSession().size();
                matchedPurchases += bought.size();
            }
        }
        assertThat(checkedOrders).isGreaterThan(10);
        assertThat(matchedPurchases).isGreaterThan(5);
    }
}
