package dev.pramanquant.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Records each config file's (name, version, hash) and refuses to start if a file changed
 * without a version bump. Fail closed: a silent edit to a risk limit must not go unnoticed.
 */
@Component
/** Runs before any batch job (order 100), so a job can never start on changed, un-versioned config. */
@Order(0)
@EnableConfigurationProperties({RiskProperties.class, GuardProperties.class, CostProperties.class, UniverseProperties.class, PlanProperties.class,
        PromotionProperties.class})
public class ConfigVersionGuard implements ApplicationRunner {

    static final String RISK_FILE = "config/risk.yaml";
    static final String COSTS_FILE = "config/costs.yaml";
    static final String UNIVERSE_FILE = "config/universe.yaml";
    static final String PLANS_FILE = "config/plans.yaml";
    static final String PROMOTION_FILE = "config/promotion.yaml";

    private final JdbcClient jdbc;
    private final ConfigHasher hasher;
    private final RiskProperties risk;
    private final CostProperties costs;
    private final UniverseProperties universe;
    private final PlanProperties plans;
    private final PromotionProperties promotion;

    ConfigVersionGuard(JdbcClient jdbc, ConfigHasher hasher, RiskProperties risk, CostProperties costs,
            UniverseProperties universe, PlanProperties plans, PromotionProperties promotion) {
        this.jdbc = jdbc;
        this.hasher = hasher;
        this.risk = risk;
        this.costs = costs;
        this.universe = universe;
        this.plans = plans;
        this.promotion = promotion;
    }

    @Override
    public void run(ApplicationArguments args) {
        check("risk", risk.version(), hasher.sha256(RISK_FILE));
        check("costs", costs.version(), hasher.sha256(COSTS_FILE));
        check("universe", universe.version(), hasher.sha256(UNIVERSE_FILE));
        check("plans", plans.version(), hasher.sha256(PLANS_FILE));
        check("promotion", promotion.version(), hasher.sha256(PROMOTION_FILE));
    }

    /** Insert the version if new; if it exists, its stored hash must match. */
    void check(String name, int version, String sha256) {
        int inserted = jdbc.sql("""
                insert into config_version (name, version, sha256) values (:name, :version, :sha)
                on conflict (name, version) do nothing
                """)
                .param("name", name).param("version", version).param("sha", sha256)
                .update();
        if (inserted == 1) {
            return;
        }
        String stored = jdbc.sql("select sha256 from config_version where name = :name and version = :version")
                .param("name", name).param("version", version)
                .query(String.class).single();
        if (!stored.equals(sha256)) {
            throw new IllegalStateException("Config '" + name + "' changed but version " + version
                    + " was not bumped. Raise the version in the file, then restart.");
        }
    }
}
