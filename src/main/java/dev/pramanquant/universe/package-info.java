/**
 * The tradable universe: each month, the most liquid company shares by median traded value, computed only
 * from data available before that month. Rules live in config/universe.yaml.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Universe")
package dev.pramanquant.universe;
