package me.psikuvit.cashClash.report;

import java.util.UUID;

/**
 * One /report, as kept in reports.yml.
 *
 * @param time        when it was made, in epoch millis
 * @param description what the reporter typed, "" for every category but Other
 */
public record Report(long time, UUID reporter, String reporterName, UUID reported, String reportedName,
                     ReportCategory category, String description) {
}
