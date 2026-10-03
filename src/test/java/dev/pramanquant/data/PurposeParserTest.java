package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.data.PurposeParser.Kind;
import dev.pramanquant.data.PurposeParser.Part;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PurposeParserTest {

    private static Part only(String purpose) {
        List<Part> parts = PurposeParser.parse(purpose);
        assertThat(parts).hasSize(1);
        return parts.get(0);
    }

    // ---- strings seen in NSE's PR archive for 1 Oct 2026

    @Test
    void readsAFaceValueSplit() {
        Part p = only("FVSPLT FRM RS 10 TO RS 2");
        assertThat(p.kind()).isEqualTo(Kind.SPLIT);
        assertThat(p.fvFrom()).isEqualByComparingTo("10");
        assertThat(p.fvTo()).isEqualByComparingTo("2");
        assertThat(p.priceFactor()).isEqualByComparingTo("0.2");
    }

    @Test
    void readsABonusAsNewSharesForSharesHeld() {
        Part p = only("BONUS 1:1");
        assertThat(p.kind()).isEqualTo(Kind.BONUS);
        assertThat(p.priceFactor()).isEqualByComparingTo("0.5");
        assertThat(only("BONUS 2:1").priceFactor()).isEqualByComparingTo("0.3333333333");
    }

    @Test
    void readsDividendsWithTheirKind() {
        assertThat(only("DIV - RE 1 PER SH")).extracting(Part::kind, Part::label)
                .containsExactly(Kind.DIVIDEND, "DIVIDEND");
        assertThat(only("DIV - RS 1.50 PER SH").amount()).isEqualByComparingTo("1.50");
        Part interim = only("INTDIV - RS 8 PER SH");
        assertThat(interim.label()).isEqualTo("INTERIM");
        assertThat(interim.amount()).isEqualByComparingTo("8");
        assertThat(interim.priceFactor()).isNull(); // needs the price; adjusted later
    }

    @Test
    void readsARightsIssue() {
        Part p = only("RGHTS 2:21 @PRM RS 748/-");
        assertThat(p.kind()).isEqualTo(Kind.RIGHTS);
        assertThat(p.ratioNew()).isEqualByComparingTo("2");
        assertThat(p.ratioOld()).isEqualByComparingTo("21");
        assertThat(p.amount()).isEqualByComparingTo("748");
    }

    @Test
    void recognisesDemergersAndDebtEventsWithoutNumbers() {
        assertThat(only("DEMERGER").kind()).isEqualTo(Kind.DEMERGER);
        assertThat(only("INTEREST PAYMENT").kind()).isEqualTo(Kind.NO_PRICE_EFFECT);
        assertThat(only("INT PAYMENT/PART REDMPTN").kind()).isEqualTo(Kind.NO_PRICE_EFFECT);
    }

    // ---- other layouts we expect in older files; adjust when the real history shows otherwise

    @Test
    void readsSeveralMeaningsInOnePurpose() {
        List<Part> parts = PurposeParser.parse("FVSPLT FRM RS 10 TO RS 2 / BONUS 1:1");
        assertThat(parts).extracting(Part::kind).containsExactly(Kind.SPLIT, Kind.BONUS);

        List<Part> divs = PurposeParser.parse("INT DIV-RS 2.50 PER SH/SPL DIV-RS 5 PER SH");
        assertThat(divs).extracting(Part::label).containsExactly("INTERIM", "SPECIAL");
        assertThat(divs).extracting(Part::amount).containsExactly(new BigDecimal("2.50"), new BigDecimal("5"));
    }

    @Test
    void readsOlderWordings() {
        assertThat(only("FV SPLIT FROM RS 10/- TO RE 1/-").priceFactor()).isEqualByComparingTo("0.1");
        assertThat(only("AGM/DIV - RS 3 PER SH").amount()).isEqualByComparingTo("3");
        assertThat(only("ANNUAL GENERAL MEETING/DIVIDEND RS.2.50 PER SHARE").amount()).isEqualByComparingTo("2.50");
        Part consolidation = only("CONSOLIDATION FRM RE 1 TO RS 10");
        assertThat(consolidation.kind()).isEqualTo(Kind.CONSOLIDATION);
        assertThat(consolidation.priceFactor()).isEqualByComparingTo("10");
    }

    @Test
    void neverGuessesMissingNumbers() {
        Part bonus = only("BONUS");
        assertThat(bonus.kind()).isEqualTo(Kind.BONUS);
        assertThat(bonus.priceFactor()).isNull();
        assertThat(only("DIVIDEND 20%").amount()).isNull();
        assertThat(PurposeParser.parse("CONV TO INDEX SCHEME")).isEmpty(); // not understood: shows up in the report
    }

    // ---- wordings from the 2016-2024 archives

    @Test
    void readsOlderArchiveWordings() {
        assertThat(only("BONUS 1:2").priceFactor()).isEqualByComparingTo("0.6666666667");
        Part interim = only("INT DIV-RS 6 PR SH");
        assertThat(interim.label()).isEqualTo("INTERIM");
        assertThat(interim.amount()).isEqualByComparingTo("6");
        assertThat(only("INTERIM DIVIDEND").amount()).isNull();
        assertThat(only("BUYBACK OF SHARES").kind()).isEqualTo(Kind.NO_PRICE_EFFECT);
        assertThat(only("EGM").kind()).isEqualTo(Kind.NO_PRICE_EFFECT);
    }

    @Test
    void aBonusOfPreferenceSharesOrDebenturesHasNoPriceFactor() {
        Part tvs = only("SCH AGMT-BONUS NCRPS 4:1");
        assertThat(tvs.kind()).isEqualTo(Kind.BONUS);
        assertThat(tvs.priceFactor()).isNull();
        assertThat(only("SCH AGMT-BONUS DEBT1:1").priceFactor()).isNull();
        assertThat(only("BONUS 10:1").priceFactor()).isEqualByComparingTo("0.0909090909");
    }

    @Test
    void readsTheOlderShortFormsUsedUntilAbout2018() {
        // Real purposes from the history: Bajaj Finance 2016, Sunil Hitech 2016, 8K Miles 2016, Dwarkesh 2017
        List<Part> bajaj = PurposeParser.parse("BON 1:1/SPLIT RS.10TORS.2");
        assertThat(bajaj).extracting(Part::kind).containsExactly(Kind.SPLIT, Kind.BONUS);
        assertThat(bajaj).extracting(Part::priceFactor).usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactly(new BigDecimal("0.2"), new BigDecimal("0.5"));
        assertThat(PurposeParser.parse("BON 1:1/SPLIT RS10 TO RE1")).extracting(Part::priceFactor)
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactly(new BigDecimal("0.1"), new BigDecimal("0.5"));
        assertThat(PurposeParser.parse("BON 1:3/SPLIT RS.10TORS.5")).extracting(Part::priceFactor)
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactly(new BigDecimal("0.5"), new BigDecimal("0.75"));
        List<Part> dwarkesh = PurposeParser.parse("AGM/DIVRS10/STK SPT10 TO1");
        assertThat(dwarkesh).extracting(Part::kind).containsExactly(Kind.SPLIT, Kind.DIVIDEND);
        assertThat(dwarkesh.get(0).priceFactor()).isEqualByComparingTo("0.1");
        // "BON" is a whole word only: a bond is not a bonus
        assertThat(PurposeParser.parse("BOND REDEMPTION")).extracting(Part::kind).containsExactly(Kind.NO_PRICE_EFFECT);
        assertThat(PurposeParser.parse("SEPT INTEREST")).extracting(Part::kind).containsExactly(Kind.NO_PRICE_EFFECT);
    }

    @Test
    void readsSchemesCapitalReductionsAndDelistings() {
        assertThat(only("SCHEME OF ARRANGEMENT").kind()).isEqualTo(Kind.SCHEME);
        assertThat(only("MERGER").kind()).isEqualTo(Kind.SCHEME);
        assertThat(only("CAPITAL REDUCTION").kind()).isEqualTo(Kind.CAPITAL_REDUCTION);
        assertThat(only("CAP RED RS 10 TO RS 2").kind()).isEqualTo(Kind.CAPITAL_REDUCTION);
        assertThat(only("DELIST- NCLT ORDER").kind()).isEqualTo(Kind.DELISTING);
        assertThat(only("EXTRA GENREAL MEETING").kind()).isEqualTo(Kind.NO_PRICE_EFFECT); // typo as published
        assertThat(only("EOGM").kind()).isEqualTo(Kind.NO_PRICE_EFFECT);
    }

    @Test
    void readsDecimalCommasAndTightlyPackedSplits() {
        assertThat(only("DIV - RS 2,50 PER SH").amount()).isEqualByComparingTo("2.50");
        assertThat(only("DIVIDEND-RS.18.50 PR SHR").amount()).isEqualByComparingTo("18.50");
        assertThat(only("FV SPLT FRM761.25TO76.125").priceFactor()).isEqualByComparingTo("0.1");
        assertThat(only("FVSPLTFRM RS 100 TO RE 1").priceFactor()).isEqualByComparingTo("0.01");
    }
}
