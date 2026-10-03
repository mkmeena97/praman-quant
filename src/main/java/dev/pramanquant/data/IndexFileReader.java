package dev.pramanquant.data;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads NSE's daily index closing file. Strict like the other readers: an unknown header, a wrong column count,
 * a date that disagrees with the file name, a duplicate index or an unreadable number refuses the file. A dash
 * means "not published" and becomes empty; a row without a closing value is counted and skipped.
 */
final class IndexFileReader {

    static final List<String> HEADER = List.of("Index Name", "Index Date", "Open Index Value", "High Index Value",
            "Low Index Value", "Closing Index Value", "Points Change", "Change(%)", "Volume", "Turnover (Rs. Cr.)",
            "P/E", "P/B", "Div Yield");

    record Row(String name, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
            BigDecimal pointsChange, BigDecimal changePct, Long volume, BigDecimal turnoverCr,
            BigDecimal pe, BigDecimal pb, BigDecimal divYield) {}

    record IndexFile(String fileName, LocalDate tradeDate, List<Row> rows, int skipped, String sha256) {}

    private static final Pattern NAME = Pattern.compile("(?i)^ind_close_all_(\\d{2})(\\d{2})(\\d{4})\\.csv$");
    private static final DateTimeFormatter DAY_FIRST = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    /** A few files (6, 10 and 11 April 2023) write the date month first: "04-06-2023" for 6 April. */
    private static final DateTimeFormatter MONTH_FIRST = DateTimeFormatter.ofPattern("MM-dd-yyyy");
    private static final Pattern NUMBER = Pattern.compile("^-?(\\d+(\\.\\d*)?|\\.\\d+)$");

    private IndexFileReader() {}

    static IndexFile read(String fileName, byte[] bytes) {
        Matcher m = NAME.matcher(fileName);
        if (!m.matches()) {
            throw new BhavcopyParseException(fileName + ": not an index file name (expected ind_close_all_DDMMYYYY.csv)");
        }
        LocalDate fileDate;
        try {
            fileDate = LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(1)));
        } catch (DateTimeException e) {
            throw new BhavcopyParseException(fileName + ": the date in the file name is not a real date");
        }
        String csv = new String(bytes, StandardCharsets.UTF_8);
        if (csv.startsWith("﻿")) {
            csv = csv.substring(1);
        }
        String[] lines = csv.split("\n", -1);
        if (!BcFileReader.splitCsv(strip(lines[0])).equals(HEADER)) {
            throw new BhavcopyParseException(fileName + " line 1: unknown index-file header: " + strip(lines[0]));
        }
        List<Row> rows = new ArrayList<>();
        Set<String> names = new HashSet<>();
        int skipped = 0;
        for (int i = 1; i < lines.length; i++) {
            String line = strip(lines[i]);
            if (line.isBlank()) {
                continue;
            }
            int lineNo = i + 1;
            List<String> f = BcFileReader.splitCsv(line);
            if (f.size() != HEADER.size()) {
                throw fail(fileName, lineNo, "expected " + HEADER.size() + " columns but found " + f.size());
            }
            String name = f.get(0).trim();
            if (name.isEmpty()) {
                throw fail(fileName, lineNo, "index name is empty");
            }
            LocalDate date = parseDate(f.get(1).trim(), DAY_FIRST);
            if (date == null) {
                throw fail(fileName, lineNo, "unreadable date '" + f.get(1) + "'");
            }
            // Month-first is accepted only when it gives exactly the file's own date, so it cannot hide a wrong file.
            if (!date.equals(fileDate) && !fileDate.equals(parseDate(f.get(1).trim(), MONTH_FIRST))) {
                throw fail(fileName, lineNo, "row is dated " + date + " but the file name says " + fileDate);
            }
            if (!names.add(name.toLowerCase(Locale.ROOT))) {
                throw fail(fileName, lineNo, "duplicate index " + name);
            }
            BigDecimal close = number(fileName, lineNo, "close", f.get(5));
            if (close == null) {
                skipped++;
                continue;
            }
            BigDecimal volume = number(fileName, lineNo, "volume", f.get(8));
            rows.add(new Row(name, number(fileName, lineNo, "open", f.get(2)), number(fileName, lineNo, "high", f.get(3)),
                    number(fileName, lineNo, "low", f.get(4)), close, number(fileName, lineNo, "points change", f.get(6)),
                    number(fileName, lineNo, "change %", f.get(7)), volume == null ? null : volume.longValueExact(),
                    number(fileName, lineNo, "turnover", f.get(9)), number(fileName, lineNo, "P/E", f.get(10)),
                    number(fileName, lineNo, "P/B", f.get(11)), number(fileName, lineNo, "dividend yield", f.get(12))));
        }
        return new IndexFile(fileName, fileDate, List.copyOf(rows), skipped, sha256(bytes));
    }

    private static LocalDate parseDate(String s, DateTimeFormatter format) {
        try {
            return LocalDate.parse(s, format);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** "-" or empty means not published. Anything else must be a plain number (".88" and "-.88" allowed). */
    private static BigDecimal number(String file, int line, String field, String raw) {
        String s = raw.trim();
        if (s.isEmpty() || s.equals("-")) {
            return null;
        }
        if (!NUMBER.matcher(s).matches()) {
            throw fail(file, line, field + " is not a plain number: '" + raw + "'");
        }
        return new BigDecimal(s.startsWith("-.") ? "-0" + s.substring(1) : s.startsWith(".") ? "0" + s : s);
    }

    private static BhavcopyParseException fail(String file, int line, String why) {
        return new BhavcopyParseException(file + " line " + line + ": " + why);
    }

    private static String strip(String s) {
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
