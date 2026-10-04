package dev.pramanquant.filings;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.filings.FilingChunks.Chunk;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class FilingChunksTest {

    static final LocalDate ANCHOR = LocalDate.of(2016, 1, 1);
    static final LocalDate TODAY = LocalDate.of(2026, 10, 4);

    @Test
    void weeklyChunksAreAlignedSoEveryRunUsesTheSameFileNames() {
        // 2024-06-03 is 3076 days after the anchor: chunk 439 starts 2024-05-31 (day 3073)
        List<Chunk> c = FilingChunks.chunks(FilingKind.INSIDER, ANCHOR, LocalDate.of(2024, 6, 3),
                LocalDate.of(2024, 6, 10), TODAY);
        assertThat(c).hasSize(2);
        assertThat(c.get(0).from()).isEqualTo(LocalDate.of(2024, 5, 31));
        assertThat(c.get(0).to()).isEqualTo(LocalDate.of(2024, 6, 6));
        assertThat(c.get(1).from()).isEqualTo(LocalDate.of(2024, 6, 7));
        assertThat(c.get(0).fileName()).isEqualTo("insider_2024-05-31_2024-06-06.json");
        // Asking for a different range inside the same weeks gives the same files
        assertThat(FilingChunks.chunks(FilingKind.INSIDER, ANCHOR, LocalDate.of(2024, 6, 5),
                LocalDate.of(2024, 6, 8), TODAY)).isEqualTo(c);
    }

    @Test
    void dailyChunksAndTheLastChunkStopsAtToday() {
        List<Chunk> c = FilingChunks.chunks(FilingKind.ANNOUNCEMENTS, ANCHOR, LocalDate.of(2026, 10, 2),
                LocalDate.of(2026, 12, 31), TODAY);
        assertThat(c).hasSize(3);
        assertThat(c.get(2).to()).isEqualTo(TODAY);
        List<Chunk> w = FilingChunks.chunks(FilingKind.RESULTS, ANCHOR, LocalDate.of(2026, 10, 1), TODAY, TODAY);
        assertThat(w.get(w.size() - 1).to()).isEqualTo(TODAY);
    }

    @Test
    void recentChunksAreFetchedAgainOldOnesNot() {
        Chunk old = new Chunk(FilingKind.ANNOUNCEMENTS, LocalDate.of(2026, 9, 30), LocalDate.of(2026, 9, 30));
        Chunk recent = new Chunk(FilingKind.ANNOUNCEMENTS, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 1));
        assertThat(old.mayStillChange(TODAY, 3)).isFalse();
        assertThat(recent.mayStillChange(TODAY, 3)).isTrue();
    }

    @Test
    void fileNamesRoundTripAndOthersAreIgnored() {
        Chunk c = new Chunk(FilingKind.RESULTS, LocalDate.of(2024, 5, 31), LocalDate.of(2024, 6, 6));
        assertThat(FilingChunks.parse(c.fileName())).isEqualTo(c);
        assertThat(FilingChunks.parse("results_2024-05-31_2024-06-06.json.part")).isNull();
        assertThat(FilingChunks.parse("news_2024-05-31_2024-06-06.json")).isNull();
        assertThat(FilingChunks.parse("missing-days.txt")).isNull();
    }

    @Test
    void anHtmlPageIsNotMistakenForAnEmptyDay() {
        assertThat(FilingChunks.looksLikeJson(bytes("[]"))).isTrue();
        assertThat(FilingChunks.looksLikeJson(bytes("﻿ {\"data\":[]}"))).isTrue();
        assertThat(FilingChunks.looksLikeJson(bytes("<!DOCTYPE html><html>Access Denied"))).isFalse();
        assertThat(FilingChunks.looksLikeJson(bytes("   "))).isFalse();
    }

    @Test
    void urlsUseNseDateFormat() {
        assertThat(FilingKind.INSIDER.url(LocalDate.of(2024, 6, 3), LocalDate.of(2024, 6, 9))).isEqualTo(
                "https://www.nseindia.com/api/corporates-pit?index=equities&from_date=03-06-2024&to_date=09-06-2024");
    }

    static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
