/**
 * Company filings from NSE: announcements, insider and promoter trades (SEBI insider-trading disclosures) and
 * quarterly results filings, each with the time it was published. Downloaded as NSE serves them, kept unchanged
 * on disk and in the database, and read through views. The basis of the event rules (results surprise, promoter
 * buying), the negative-news risk filter and, later, news features.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Filings")
package dev.pramanquant.filings;
