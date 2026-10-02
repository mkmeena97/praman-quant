package dev.pramanquant.data;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads one NSE daily equity file (.csv or .zip, either layout). Fail closed: an unknown header, a
 * short row, a number with more than two decimals, mixed dates, a duplicate key or a file name that
 * disagrees with its content rejects the whole file with a message naming the line.
 */
public final class BhavcopyParser {

    private static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final Pattern DECIMAL = Pattern.compile("\\d+(\\.\\d+)?");
    private static final Pattern INTEGER = Pattern.compile("\\d+");
    private static final Pattern OLD_NAME =
            Pattern.compile("^cm(\\d{2}[A-Z]{3}\\d{4})bhav\\.csv(\\.zip)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEW_NAME =
            Pattern.compile("^BhavCopy_NSE_CM_0_0_0_(\\d{8})_F_0000\\.csv(\\.zip)?$", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter COMPACT = DateTimeFormatter.BASIC_ISO_DATE;
    private static final Map<String, Integer> MONTHS = Map.ofEntries(
            Map.entry("JAN", 1), Map.entry("FEB", 2), Map.entry("MAR", 3), Map.entry("APR", 4),
            Map.entry("MAY", 5), Map.entry("JUN", 6), Map.entry("JUL", 7), Map.entry("AUG", 8),
            Map.entry("SEP", 9), Map.entry("OCT", 10), Map.entry("NOV", 11), Map.entry("DEC", 12));

    /** @param fileName the bare file name, for example cm05JUN2024bhav.csv.zip */
    public ParsedFile parse(String fileName, byte[] fileBytes) {
        String csv = decode(fileName.toLowerCase(Locale.ROOT).endsWith(".zip")
                ? unzip(fileName, fileBytes) : fileBytes);
        String[] lines = csv.split("\n", -1);
        int count = lines.length;
        if (count > 0 && lines[count - 1].isEmpty()) {
            count--;
        }
        if (count < 2) {
            throw fail(fileName, 1, "file has no data rows");
        }

        String headerLine = strip(lines[0]);
        if (headerLine.startsWith("﻿")) {
            headerLine = headerLine.substring(1);
        }
        List<String> header = Arrays.asList(headerLine.split(",", -1));
        BhavcopyFormat format = BhavcopyFormat.detect(header);
        if (format == null) {
            throw fail(fileName, 1, "unknown header, not an NSE daily equity file: " + abbreviate(headerLine));
        }

        BhavcopyFormat.Layout c = format.layout;
        List<DailyPrice> rows = new ArrayList<>(count - 1);
        Set<String> keys = new HashSet<>();
        LocalDate fileDate = null;
        for (int i = 1; i < count; i++) {
            int lineNo = i + 1;
            String line = strip(lines[i]);
            if (line.isEmpty()) {
                throw fail(fileName, lineNo, "blank line");
            }
            if (line.indexOf('"') >= 0) {
                throw fail(fileName, lineNo, "quoted field; this layout never uses quotes");
            }
            String[] f = line.split(",", -1);
            if (f.length != header.size()) {
                throw fail(fileName, lineNo, "expected " + header.size() + " columns but found " + f.length);
            }
            LocalDate date = format == BhavcopyFormat.OLD_CM
                    ? oldDate(fileName, lineNo, f[c.date()])
                    : isoDate(fileName, lineNo, f[c.date()]);
            if (fileDate == null) {
                fileDate = date;
            } else if (!fileDate.equals(date)) {
                throw fail(fileName, lineNo, "mixed dates in one file: " + fileDate + " and " + date);
            }
            String symbol = required(fileName, lineNo, "symbol", f[c.symbol()]);
            String series = required(fileName, lineNo, "series", f[c.series()]);
            if (!keys.add(symbol + "\u0000" + series)) {
                throw fail(fileName, lineNo, "duplicate row for " + symbol + " " + series);
            }
            String isin = f[c.isin()].trim();
            rows.add(new DailyPrice(date, symbol, series, isin.isEmpty() ? null : isin,
                    price(fileName, lineNo, "open", f[c.open()]),
                    price(fileName, lineNo, "high", f[c.high()]),
                    price(fileName, lineNo, "low", f[c.low()]),
                    price(fileName, lineNo, "close", f[c.close()]),
                    lastPrice(fileName, lineNo, series, f[c.last()]),
                    price(fileName, lineNo, "previous close", f[c.prevClose()]),
                    whole(fileName, lineNo, "traded quantity", f[c.qty()]),
                    price(fileName, lineNo, "traded value", f[c.value()]),
                    (int) Math.min(whole(fileName, lineNo, "trades", f[c.trades()]), Integer.MAX_VALUE)));
        }

        LocalDate nameDate = dateInFileName(fileName);
        if (nameDate != null && !nameDate.equals(fileDate)) {
            throw new BhavcopyParseException(fileName + ": the file name says " + nameDate
                    + " but the rows are dated " + fileDate);
        }
        return new ParsedFile(fileName, format, fileDate, List.copyOf(rows), sha256(fileBytes));
    }

    private static LocalDate dateInFileName(String fileName) {
        try {
            Matcher m = OLD_NAME.matcher(fileName);
            if (m.matches()) {
                String s = m.group(1).toUpperCase(Locale.ROOT);
                return LocalDate.of(Integer.parseInt(s.substring(5)), MONTHS.get(s.substring(2, 5)),
                        Integer.parseInt(s.substring(0, 2)));
            }
            m = NEW_NAME.matcher(fileName);
            if (m.matches()) {
                return LocalDate.parse(m.group(1), COMPACT);
            }
        } catch (DateTimeException | NullPointerException e) {
            throw new BhavcopyParseException(fileName + ": the date in the file name is not a real date");
        }
        return null;
    }

    /**
     * The last traded price. Debt and other thinly traded series can have no last price: the old layout
     * prints 0.00 and the new layout (seen from July 2024) leaves the field empty. Both mean "not
     * reported" and are stored as 0.00. On EQ, the series we trade, an empty last price is not expected,
     * so it is still refused rather than guessed.
     */
    private static BigDecimal lastPrice(String file, int line, String series, String raw) {
        if (raw.trim().isEmpty() && !series.equals("EQ")) {
            return BigDecimal.ZERO.setScale(2);
        }
        return price(file, line, "last", raw);
    }

    /** Old files write the year as 4 digits, but at least one day (13 Jul 2020) used 2. The file-name check still applies. */
    private static int year(String s) {
        if (s.length() == 2) {
            return 2000 + Integer.parseInt(s);
        }
        if (s.length() == 4) {
            return Integer.parseInt(s);
        }
        throw new NumberFormatException(s); // reported as a bad date by the caller
    }

    private static LocalDate oldDate(String file, int line, String s) {
        String[] p = s.trim().toUpperCase(Locale.ROOT).split("-", -1);
        try {
            if (p.length == 3 && MONTHS.containsKey(p[1])) {
                return LocalDate.of(year(p[2]), MONTHS.get(p[1]), Integer.parseInt(p[0]));
            }
        } catch (NumberFormatException | DateTimeException ignored) {
            // falls through to the error below
        }
        throw fail(file, line, "bad date '" + s + "', expected DD-MON-YYYY or DD-MON-YY");
    }

    private static LocalDate isoDate(String file, int line, String s) {
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeException e) {
            throw fail(file, line, "bad date '" + s + "', expected YYYY-MM-DD");
        }
    }

    private static String required(String file, int line, String field, String raw) {
        String s = raw.trim();
        if (s.isEmpty()) {
            throw fail(file, line, field + " is empty");
        }
        return s;
    }

    /** Exact rupee amount with at most two decimals; more would mean rounding, which we never do. */
    private static BigDecimal price(String file, int line, String field, String raw) {
        String s = raw.trim();
        if (!DECIMAL.matcher(s).matches()) {
            throw fail(file, line, field + " is not a plain number: '" + raw + "'");
        }
        BigDecimal d = new BigDecimal(s);
        if (d.stripTrailingZeros().scale() > 2) {
            throw fail(file, line, field + " has more than 2 decimals: '" + raw + "'");
        }
        return d.setScale(2);
    }

    private static long whole(String file, int line, String field, String raw) {
        String s = raw.trim();
        if (!INTEGER.matcher(s).matches() || s.length() > 18) {
            throw fail(file, line, field + " is not a whole number: '" + raw + "'");
        }
        return Long.parseLong(s);
    }

    private static byte[] unzip(String fileName, byte[] zip) {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            byte[] found = null;
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                if (found != null) {
                    throw new BhavcopyParseException(fileName + ": the zip holds more than one file");
                }
                found = in.readNBytes(MAX_BYTES + 1);
                if (found.length > MAX_BYTES) {
                    throw new BhavcopyParseException(fileName + ": file inside the zip is too large");
                }
            }
            if (found == null) {
                throw new BhavcopyParseException(fileName + ": the zip is empty");
            }
            return found;
        } catch (IOException e) {
            throw new BhavcopyParseException(fileName + ": not a readable zip (" + e.getMessage() + ")");
        }
    }

    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new BhavcopyParseException("file is not valid UTF-8 text");
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String strip(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    private static String abbreviate(String s) {
        return s.length() <= 80 ? s : s.substring(0, 80) + "...";
    }

    private static BhavcopyParseException fail(String file, int line, String why) {
        return new BhavcopyParseException(file + " line " + line + ": " + why);
    }

    /** Convenience for callers that already hold the bytes on disk. */
    public ParsedFile parse(java.nio.file.Path path) {
        try {
            return parse(path.getFileName().toString(), java.nio.file.Files.readAllBytes(path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
