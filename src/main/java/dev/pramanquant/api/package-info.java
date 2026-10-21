/**
 * The dashboard's read-only HTTP API (JSON under /api) and the pages themselves (static files). It only shows what
 * the batch jobs computed and stored; it never changes data, places orders or runs a job.
 */
@org.springframework.modulith.ApplicationModule(displayName = "API")
package dev.pramanquant.api;
