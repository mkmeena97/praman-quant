package dev.pramanquant.data;

import java.time.LocalDate;
import java.util.List;

public record ParsedFile(String fileName, BhavcopyFormat format, LocalDate tradeDate,
        List<DailyPrice> rows, String sha256) {}
