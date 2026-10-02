package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class BhavcopyParserTest {

    static final String OLD_NAME = "cm05JUN2024bhav.csv";
    static final String NEW_NAME = "BhavCopy_NSE_CM_0_0_0_20260930_F_0000.csv";

    private final BhavcopyParser parser = new BhavcopyParser();

    static String fixture(String name) throws IOException {
        try (InputStream in = BhavcopyParserTest.class.getResourceAsStream("/nse/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private ParsedFile parse(String name, String content) {
        return parser.parse(name, content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsTheOldLayout() throws Exception {
        ParsedFile f = parse(OLD_NAME, fixture(OLD_NAME));

        assertThat(f.format()).isEqualTo(BhavcopyFormat.OLD_CM);
        assertThat(f.tradeDate()).isEqualTo(LocalDate.of(2024, 6, 5));
        assertThat(f.rows()).hasSize(8);
        DailyPrice ptcil = f.rows().stream().filter(r -> r.symbol().equals("PTCIL")).findFirst().orElseThrow();
        assertThat(ptcil.series()).isEqualTo("EQ");
        assertThat(ptcil.close()).isEqualByComparingTo("9871.20");
        assertThat(ptcil.prevClose()).isEqualByComparingTo("8226.00");
        assertThat(ptcil.tradedQty()).isEqualTo(171800L);
        assertThat(ptcil.tradedValue()).isEqualByComparingTo("1610033439.65");
        assertThat(ptcil.trades()).isEqualTo(30022);
        assertThat(ptcil.isin()).isNotBlank();
    }

    @Test
    void readsTheUdiffLayout() throws Exception {
        ParsedFile f = parse(NEW_NAME, fixture(NEW_NAME));

        assertThat(f.format()).isEqualTo(BhavcopyFormat.UDIFF_CM);
        assertThat(f.tradeDate()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(f.rows()).hasSize(7);
        DailyPrice r = f.rows().stream()
                .filter(x -> x.symbol().equals("ADROITIND") && x.series().equals("BE")).findFirst().orElseThrow();
        assertThat(r.close()).isEqualByComparingTo("248.39");
        assertThat(r.prevClose()).isEqualByComparingTo("134.00");
        assertThat(r.tradedQty()).isEqualTo(3804148L);
    }

    @Test
    void sameSymbolInTwoSeriesIsKeptAsTwoRows() throws Exception {
        ParsedFile f = parse(NEW_NAME, fixture(NEW_NAME));
        assertThat(f.rows()).filteredOn(r -> r.symbol().equals("EBGNG")).hasSize(2);
    }

    @Test
    void readsAZipWithOneCsvInside() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(OLD_NAME));
            zip.write(fixture(OLD_NAME).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        ParsedFile f = parser.parse(OLD_NAME + ".zip", bytes.toByteArray());
        assertThat(f.rows()).hasSize(8);
    }

    @Test
    void windowsLineEndingsGiveTheSameRows() throws Exception {
        ParsedFile f = parse(OLD_NAME, fixture(OLD_NAME).replace("\n", "\r\n"));
        assertThat(f.rows()).hasSize(8);
    }

    @Test
    void sameBytesGiveTheSameHash() throws Exception {
        assertThat(parse(OLD_NAME, fixture(OLD_NAME)).sha256())
                .isEqualTo(parse(OLD_NAME, fixture(OLD_NAME)).sha256())
                .hasSize(64);
    }

    @Test
    void refusesAnUnknownHeader() {
        assertThatThrownBy(() -> parse(OLD_NAME, "A,B\n1,2\n"))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("unknown header");
    }

    @Test
    void refusesARowWithTheWrongNumberOfColumns() throws Exception {
        String bad = fixture(OLD_NAME).replace("20MICRONS,EQ,161.5,", "20MICRONS,EQ,");
        assertThatThrownBy(() -> parse(OLD_NAME, bad))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("columns");
    }

    @Test
    void refusesMixedDates() throws Exception {
        String bad = fixture(OLD_NAME).replaceFirst("05-JUN-2024", "04-JUN-2024");
        assertThatThrownBy(() -> parse(OLD_NAME, bad))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("mixed dates");
    }

    @Test
    void refusesADuplicateSymbolAndSeries() throws Exception {
        String content = fixture(OLD_NAME);
        String firstRow = content.split("\n")[1];
        assertThatThrownBy(() -> parse(OLD_NAME, content + firstRow + "\n"))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("duplicate");
    }

    @Test
    void refusesAPriceWithMoreThanTwoDecimals() throws Exception {
        String bad = fixture(OLD_NAME).replace(",170.7,", ",170.777,");
        assertThatThrownBy(() -> parse(OLD_NAME, bad))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("more than 2 decimals");
    }

    @Test
    void refusesANonNumericPrice() throws Exception {
        String bad = fixture(OLD_NAME).replace(",170.7,", ",abc,");
        assertThatThrownBy(() -> parse(OLD_NAME, bad))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("not a plain number");
    }

    @Test
    void refusesAFileWhoseNameDisagreesWithItsDate() throws Exception {
        assertThatThrownBy(() -> parse("cm06JUN2024bhav.csv", fixture(OLD_NAME)))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("file name says");
    }

    @Test
    void refusesQuotedFields() throws Exception {
        String bad = fixture(OLD_NAME).replace("20MICRONS", "\"20MICRONS\"");
        assertThatThrownBy(() -> parse(OLD_NAME, bad))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("quoted");
    }

    @Test
    void refusesAHeaderOnlyFile() {
        assertThatThrownBy(() -> parse(OLD_NAME, "SYMBOL,SERIES\n"))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("no data rows");
    }

    @Test
    void refusesTextThatIsNotUtf8() {
        assertThatThrownBy(() -> parser.parse(OLD_NAME, new byte[] {(byte) 0xff, (byte) 0xfe, 0x41}))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("UTF-8");
    }

    @Test
    void priceScaleIsAlwaysTwoDecimals() throws Exception {
        ParsedFile f = parse(OLD_NAME, fixture(OLD_NAME));
        assertThat(f.rows()).allSatisfy(r -> {
            assertThat(r.open().scale()).isEqualTo(2);
            assertThat(r.tradedValue().scale()).isEqualTo(2);
        });
        assertThat(f.rows().get(0).open()).isEqualTo(new BigDecimal("920.10"));
    }

    // Real rows from the 8 July 2024 file: an EQ stock with a last price, and an NCD (series AT) without one.
    private static final String JULY_NAME = "BhavCopy_NSE_CM_0_0_0_20240708_F_0000.csv";
    private static final String EQ_ROW = "2024-07-08,2024-07-08,CM,NSE,STK,3965,INE474C01023,REMSONSIND,EQ,,,,,"
            + "REMSONS INDUSTRIES LTD,200.00,211.00,197.20,202.40,201.85,207.55,,202.00,,,105967,21348357.00,2783,F1,1,,,,,";
    private static final String NCD_ROW = "2024-07-08,2024-07-08,CM,NSE,STK,17505,INE148I07OO1,IBHFZC25B,AT,,,,,"
            + "SEC RE NCD SR III,1044.00,1050.60,1044.00,1047.79,,1045.00,,1047.79,,,60,62832.38,3,F1,1,,,,,";

    private static String julyFile(String... rows) throws IOException {
        String header = fixture(NEW_NAME).split("\n")[0];
        return header + "\n" + String.join("\n", rows) + "\n";
    }

    @Test
    void aBlankLastPriceOnADebtSeriesMeansNotReported() throws Exception {
        ParsedFile f = parse(JULY_NAME, julyFile(EQ_ROW, NCD_ROW));

        DailyPrice ncd = f.rows().stream().filter(r -> r.symbol().equals("IBHFZC25B")).findFirst().orElseThrow();
        assertThat(ncd.last()).isEqualTo(new BigDecimal("0.00"));
        assertThat(ncd.close()).isEqualTo(new BigDecimal("1047.79"));
        DailyPrice eq = f.rows().stream().filter(r -> r.symbol().equals("REMSONSIND")).findFirst().orElseThrow();
        assertThat(eq.last()).isEqualTo(new BigDecimal("201.85"));
    }

    @Test
    void aBlankLastPriceOnEqIsStillRefused() throws Exception {
        String blankEq = EQ_ROW.replace(",201.85,", ",,");
        assertThatThrownBy(() -> parse(JULY_NAME, julyFile(blankEq, NCD_ROW)))
                .isInstanceOf(BhavcopyParseException.class)
                .hasMessageContaining("last is not a plain number");
    }

    // Real rows from the two old-layout days that the first full load refused.
    private static final String OLD_HEADER_NO_TRAILING_COMMA =
            "SYMBOL,SERIES,OPEN,HIGH,LOW,CLOSE,LAST,PREVCLOSE,TOTTRDQTY,TOTTRDVAL,TIMESTAMP,TOTALTRADES,ISIN";
    private static final String ROW_2017 =
            "20MICRONS,EQ,40.3,41.2,39.2,40.75,40.6,39.05,22313,906211,10-JUL-2017,128,INE144J01027";
    private static final String ROW_2020 =
            "20MICRONS,EQ,32.85,33.85,31.85,33.45,33.85,32.3,187303,6187285.7,13-Jul-20,1382,INE144J01027";

    @Test
    void readsAnOldDayWhoseHeaderHasNoTrailingComma() {
        ParsedFile f = parse("cm10JUL2017bhav.csv", OLD_HEADER_NO_TRAILING_COMMA + "\n" + ROW_2017 + "\n");

        assertThat(f.format()).isEqualTo(BhavcopyFormat.OLD_CM);
        assertThat(f.tradeDate()).isEqualTo(LocalDate.of(2017, 7, 10));
        assertThat(f.rows()).hasSize(1);
        assertThat(f.rows().get(0).close()).isEqualTo(new BigDecimal("40.75"));
        assertThat(f.rows().get(0).isin()).isEqualTo("INE144J01027");
    }

    @Test
    void readsAnOldDayWithATwoDigitYear() {
        ParsedFile f = parse("cm13JUL2020bhav.csv", OLD_HEADER_NO_TRAILING_COMMA + "\n" + ROW_2020 + "\n");

        assertThat(f.tradeDate()).isEqualTo(LocalDate.of(2020, 7, 13));
        assertThat(f.rows().get(0).tradedValue()).isEqualTo(new BigDecimal("6187285.70"));
    }

    @Test
    void aTwoDigitYearStillHasToAgreeWithTheFileName() {
        assertThatThrownBy(() -> parse("cm14JUL2020bhav.csv", OLD_HEADER_NO_TRAILING_COMMA + "\n" + ROW_2020 + "\n"))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("file name says");
    }

    @Test
    void refusesAYearThatIsNeitherTwoNorFourDigits() {
        String row = ROW_2020.replace("13-Jul-20", "13-Jul-202");
        assertThatThrownBy(() -> parse("cm13JUL2020bhav.csv", OLD_HEADER_NO_TRAILING_COMMA + "\n" + row + "\n"))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("bad date");
    }
}
