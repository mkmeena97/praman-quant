/**
 * Versioned configuration: risk limits and cost rates. Every value that can change a
 * recommendation lives in a YAML file under config/, is hashed, and is recorded in the
 * config_version table so a past recommendation shows which limits applied.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Config")
package dev.pramanquant.config;
