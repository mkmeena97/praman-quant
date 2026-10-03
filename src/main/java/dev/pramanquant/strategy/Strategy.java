package dev.pramanquant.strategy;

import dev.pramanquant.market.MarketView;
import java.util.List;

/** Proposes buy candidates at the close of each trading day, seeing only the market up to that close. */
public interface Strategy {

    String name();

    List<Signal> signals(MarketView view);
}
