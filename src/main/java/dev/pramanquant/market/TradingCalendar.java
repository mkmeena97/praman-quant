package dev.pramanquant.market;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/** The exchange's trading days, in order. Days are addressed by index (0 = first day). */
public final class TradingCalendar {

    private final LocalDate[] days;

    public TradingCalendar(List<LocalDate> days) {
        this.days = days.toArray(LocalDate[]::new);
        for (int i = 1; i < this.days.length; i++) {
            if (!this.days[i].isAfter(this.days[i - 1])) {
                throw new IllegalArgumentException("calendar not strictly increasing at " + this.days[i]);
            }
        }
    }

    /** The first n trading days. */
    TradingCalendar first(int n) {
        return new TradingCalendar(java.util.Arrays.asList(Arrays.copyOf(days, n)));
    }

    public int size() {
        return days.length;
    }

    public LocalDate day(int index) {
        return days[index];
    }

    /** Index of the date, or -1 if it is not a trading day. */
    public int indexOf(LocalDate date) {
        int i = Arrays.binarySearch(days, date);
        return i >= 0 ? i : -1;
    }

    /** Index of the first trading day on or after the date, or size() if there is none. */
    public int ceilingIndex(LocalDate date) {
        int i = Arrays.binarySearch(days, date);
        return i >= 0 ? i : -i - 1;
    }

    /** Index of the last trading day on or before the date, or -1 if there is none. */
    public int floorIndex(LocalDate date) {
        int i = Arrays.binarySearch(days, date);
        return i >= 0 ? i : -i - 2;
    }

    /** Market open and close, India time. */
    static final java.time.LocalTime OPEN = java.time.LocalTime.of(9, 15);
    static final java.time.LocalTime CLOSE = java.time.LocalTime.of(15, 30);

    /**
     * Index of the first trading day whose 9:15 open comes after the moment (India time): the first session anyone
     * could act in. Equals size() if there is none yet.
     */
    public int firstOpenAfter(java.time.LocalDateTime t) {
        return ceilingIndex(t.toLocalTime().isBefore(OPEN) ? t.toLocalDate() : t.toLocalDate().plusDays(1));
    }

    /** Index of the last trading day whose 15:30 close came at or before the moment (India time), or -1. */
    public int lastCloseBefore(java.time.LocalDateTime t) {
        return floorIndex(t.toLocalTime().isBefore(CLOSE) ? t.toLocalDate().minusDays(1) : t.toLocalDate());
    }
}
