package dev.pramanquant.data;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads the corporate-action file (bcddmmyyyy.csv) out of an NSE PR archive (PRddmmyy.zip). Strict like the
 * price parser: an unknown header, a wrong column count, an unreadable date or a file whose dates disagree with
 * its name is refused, so a layout change can never slip in silently. Rows without an ex-date are counted and
 * skipped (treasury bills and state bonds publish none).
 */
final class BcFileReader {

    static final List<String> HEADER = List.of("SERIES", "SYMBOL", "SECURITY", "RECORD_DT", "BC_STRT_DT",
            "BC_END_DT", "EX_DT", "ND_STRT_DT", "ND_END_DT", "PURPOSE");

    /** One corporate action as listed on one day. */
    record Row(String series, String symbol, String security, LocalDate recordDate, LocalDate exDate,
            String purpose) {}

    record BcFile(String zipName, LocalDate fileDate, List<Row> rows, int skipped, String sha256) {}

    private static final Pattern ZIP_NAME = Pattern.compile("(?i)^PR(\\d{2})(\\d{2})(\\d{2})\\.zip$");
    private static final Pattern BC_NAME = Pattern.compile("(?i)^bc(\\d{2})(\\d{2})(\\d{2}|\\d{4})\\.csv$");
    private static final DateTimeFormatter DD_MON_YYYY = new DateTimeFormatterBuilder()
            .parseCaseInsensitive().appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH);
    /** Files before the current layout write 07/01/2016 for 7 January (day first, checked on real files). */
    private static final DateTimeFormatter DD_MM_YYYY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** A few 2016 files write 02-05-2016 for 2 May (day first, like the slash dates). */
    private static final DateTimeFormatter DD_MM_YYYY_DASH = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    /** Debt events, the only rows NSE has been seen to publish without a series code. */
    private static final Pattern DEBT_ONLY_PURPOSE = Pattern.compile(
            "(?i)^\\s*(INTEREST|INT\\.?\\s*PA?YM\\w*|REDEMP\\w*|REDMP\\w*)[A-Z /.&-]*$");

    private BcFileReader() {}

    static BcFile read(String zipName, byte[] zipBytes) {
        Matcher z = ZIP_NAME.matcher(zipName);
        if (!z.matches()) {
            throw new BhavcopyParseException(zipName + ": not a PR archive name (expected PRddmmyy.zip)");
        }
        LocalDate fileDate = date(zipName, z.group(1), z.group(2), z.group(3));

        String csv = null;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                String name = e.getName().replace('\\', '/');
                name = name.substring(name.lastIndexOf('/') + 1);
                Matcher b = BC_NAME.matcher(name);
                if (b.matches()) {
                    if (csv != null) {
                        throw new BhavcopyParseException(zipName + ": more than one corporate-action file");
                    }
                    LocalDate bcDate = date(zipName, b.group(1), b.group(2), b.group(3));
                    if (!bcDate.equals(fileDate)) {
                        throw new BhavcopyParseException(zipName + ": contains " + name + ", which is for " + bcDate);
                    }
                    csv = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            throw new BhavcopyParseException(zipName + ": not a readable zip file (" + e.getMessage() + ")");
        }
        if (csv == null) {
            throw new BhavcopyParseException(zipName + ": no corporate-action file (bc...csv) inside");
        }
        return parse(zipName, fileDate, csv, sha256(zipBytes));
    }

    static BcFile parse(String zipName, LocalDate fileDate, String csv, String sha256) {
        if (csv.startsWith("\uFEFF")) {
            csv = csv.substring(1);
        }
        if (csv.isBlank()) {
            // Seen once (10 Jan 2022): an empty file, meaning no corporate actions listed that day.
            return new BcFile(zipName, fileDate, List.of(), 0, sha256);
        }
        String[] lines = csv.split("\n", -1);
        if (lines.length == 0 || !splitCsv(strip(lines[0])).equals(HEADER)) {
            throw new BhavcopyParseException(zipName + " line 1: unknown corporate-action header: "
                    + (lines.length == 0 ? "" : strip(lines[0])));
        }
        Map<String, Row> rows = new LinkedHashMap<>();
        int skipped = 0;
        for (int i = 1; i < lines.length; i++) {
            String line = strip(lines[i]);
            if (line.isEmpty()) {
                continue;
            }
            int lineNo = i + 1;
            List<String> f = splitCsv(line);
            if (f.size() > HEADER.size()) {
                // PURPOSE is the last column and older files do not quote it, so a comma inside it
                // ("INT DIV-RS 5, SPL DIV-RS", "DIV - RS 2,50 PER SH") splits it. Glue it back together.
                List<String> glued = new ArrayList<>(f.subList(0, HEADER.size() - 1));
                glued.add(String.join(",", f.subList(HEADER.size() - 1, f.size())));
                f = glued;
            }
            if (f.size() != HEADER.size()) {
                throw new BhavcopyParseException(zipName + " line " + lineNo + ": expected " + HEADER.size()
                        + " columns but found " + f.size());
            }
            String series = f.get(0).trim();
            String symbol = f.get(1).trim();
            String purpose = f.get(9).trim();
            if (symbol.isEmpty() || purpose.isEmpty()) {
                throw new BhavcopyParseException(zipName + " line " + lineNo + ": symbol or purpose is empty");
            }
            if (series.isEmpty()) {
                // Late-2025 files list some debt interest payments twice, once without a series code.
                if (DEBT_ONLY_PURPOSE.matcher(purpose).matches()) {
                    skipped++;
                    continue;
                }
                throw new BhavcopyParseException(zipName + " line " + lineNo
                        + ": series is empty on a row that is not a debt payment: " + purpose);
            }
            LocalDate exDate = optionalDate(zipName, lineNo, f.get(6));
            if (exDate == null) {
                skipped++;
                continue;
            }
            Row row = new Row(series, symbol, emptyToNull(f.get(2)), optionalDate(zipName, lineNo, f.get(3)),
                    exDate, purpose);
            rows.putIfAbsent(series + "\u0000" + symbol + "\u0000" + exDate + "\u0000" + purpose, row);
        }
        return new BcFile(zipName, fileDate, List.copyOf(rows.values()), skipped, sha256);
    }

    /** Splits one CSV line, honouring double quotes ("" inside quotes is a literal quote). */
    static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }

    private static LocalDate optionalDate(String file, int line, String raw) {
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            if (s.length() == 10 && s.charAt(4) == '-') {
                return LocalDate.parse(s);
            }
            if (s.length() == 10 && s.charAt(2) == '/' && s.charAt(5) == '/') {
                return LocalDate.parse(s, DD_MM_YYYY);
            }
            if (s.length() == 10 && s.charAt(2) == '-' && s.charAt(5) == '-') {
                return LocalDate.parse(s, DD_MM_YYYY_DASH);
            }
            return LocalDate.parse(s, DD_MON_YYYY);
        } catch (DateTimeException e) {
            throw new BhavcopyParseException(file + " line " + line + ": unreadable date '" + s + "'");
        }
    }

    private static LocalDate date(String file, String dd, String mm, String yy) {
        try {
            int year = yy.length() == 2 ? 2000 + Integer.parseInt(yy) : Integer.parseInt(yy);
            return LocalDate.of(year, Integer.parseInt(mm), Integer.parseInt(dd));
        } catch (DateTimeException e) {
            throw new BhavcopyParseException(file + ": the date in the file name is not a real date");
        }
    }

    private static String strip(String s) {
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    private static String emptyToNull(String s) {
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
