package dev.pramanquant.costs;

import dev.pramanquant.config.CostProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CostsConfiguration {

    @Bean
    CostModel costModel(CostProperties costs) {
        return new CostModel(costs.broker(), costs.delivery());
    }
}
