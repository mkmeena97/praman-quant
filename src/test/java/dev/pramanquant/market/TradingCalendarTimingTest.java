package dev.pramanquant.market;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class TradingCalendarTimingTest {

    // Friday 2 Feb, Monday 5 Feb, Tuesday 6 Feb 2024
    final TradingCalendar cal = new TradingCalendar(List.of(LocalDate.of(2024, 2, 2), LocalDate.of(2024, 2, 5),
            LocalDate.of(2024, 2, 6)));

    @Test
    void newsAfterTheCloseIsFirstUsableAtTheNextOpen() {
        LocalDateTime fridayEvening = LocalDateTime.of(2024, 2, 2, 18, 0);
        assertThat(cal.firstOpenAfter(fridayEvening)).isEqualTo(1);
        assertThat(cal.lastCloseBefore(fridayEvening)).isEqualTo(0);
        LocalDateTime saturday = LocalDateTime.of(2024, 2, 3, 11, 0);
        assertThat(cal.firstOpenAfter(saturday)).isEqualTo(1);
        assertThat(cal.lastCloseBefore(saturday)).isEqualTo(0);
    }

    @Test
    void newsBeforeTheOpenCountsForThatDayNewsDuringTheSessionForTheNext() {
        LocalDateTime mondayEarly = LocalDateTime.of(2024, 2, 5, 9, 0);
        assertThat(cal.firstOpenAfter(mondayEarly)).isEqualTo(1);
        assertThat(cal.lastCloseBefore(mondayEarly)).isEqualTo(0);
        LocalDateTime mondayMorning = LocalDateTime.of(2024, 2, 5, 10, 0);
        assertThat(cal.firstOpenAfter(mondayMorning)).isEqualTo(2);
        assertThat(cal.lastCloseBefore(mondayMorning)).isEqualTo(0);
        LocalDateTime mondayAtTheClose = LocalDateTime.of(2024, 2, 5, 15, 30);
        assertThat(cal.firstOpenAfter(mondayAtTheClose)).isEqualTo(2);
        assertThat(cal.lastCloseBefore(mondayAtTheClose)).isEqualTo(1);
        assertThat(cal.firstOpenAfter(LocalDateTime.of(2024, 2, 6, 16, 0))).isEqualTo(3);  // not yet: size()
    }
}
