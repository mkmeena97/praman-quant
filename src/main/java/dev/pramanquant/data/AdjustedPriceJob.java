package dev.pramanquant.data;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Command-line job: rebuild adjusted prices, after the price (110) and corporate-action (115) imports. */
@Component
@Order(117)
@ConditionalOnProperty(name = "praman.adjust.build", havingValue = "true")
class AdjustedPriceJob implements ApplicationRunner {

    private final AdjustedPriceBuilder builder;

    AdjustedPriceJob(AdjustedPriceBuilder builder) {
        this.builder = builder;
    }

    @Override
    public void run(ApplicationArguments args) {
        builder.rebuild();
    }
}
