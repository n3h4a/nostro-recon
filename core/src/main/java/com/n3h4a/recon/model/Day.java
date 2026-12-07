package com.n3h4a.recon.model;

/**
 * A calendar date as a day number (days since 1970-01-01). Written by hand, rather than using java.time, so
 * the core also compiles to JavaScript for the browser demo.
 */
public final class Day implements Comparable<Day> {

    public final int epochDay;

    private Day(int epochDay) {
        this.epochDay = epochDay;
    }

    public static Day ofEpoch(int epochDay) {
        return new Day(epochDay);
    }

    public static Day of(int year, int month, int day) {
        if (month < 1 || month > 12 || day < 1 || day > lengthOfMonth(year, month)) {
            throw new IllegalArgumentException("Invalid date: " + year + "-" + month + "-" + day);
        }
        // Days from civil, Howard Hinnant's algorithm.
        int y = month <= 2 ? year - 1 : year;
        int era = (y >= 0 ? y : y - 399) / 400;
        int yoe = y - era * 400;
        int mp = (month + 9) % 12;
        int doy = (153 * mp + 2) / 5 + day - 1;
        int doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return new Day(era * 146097 + doe - 719468);
    }

    /** Parses ISO {@code YYYY-MM-DD} (a time part after 'T' is ignored). */
    public static Day parse(String iso) {
        String s = iso.trim();
        if (s.length() < 10 || s.charAt(4) != '-' || s.charAt(7) != '-') {
            throw new IllegalArgumentException("Not an ISO date: " + iso);
        }
        return of(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(5, 7)),
                Integer.parseInt(s.substring(8, 10)));
    }

    /** Parses the SWIFT {@code YYMMDD} form; years 00-79 are 2000s, 80-99 are 1900s. */
    public static Day parseYymmdd(String s) {
        int yy = Integer.parseInt(s.substring(0, 2));
        return of(yy < 80 ? 2000 + yy : 1900 + yy, Integer.parseInt(s.substring(2, 4)),
                Integer.parseInt(s.substring(4, 6)));
    }

    public int year() {
        return civil()[0];
    }

    public int month() {
        return civil()[1];
    }

    public int dayOfMonth() {
        return civil()[2];
    }

    private int[] civil() {
        int z = epochDay + 719468;
        int era = (z >= 0 ? z : z - 146096) / 146097;
        int doe = z - era * 146097;
        int yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        int y = yoe + era * 400;
        int doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        int mp = (5 * doy + 2) / 153;
        int d = doy - (153 * mp + 2) / 5 + 1;
        int m = mp < 10 ? mp + 3 : mp - 9;
        return new int[] {m <= 2 ? y + 1 : y, m, d};
    }

    /** 1 = Monday ... 7 = Sunday. 1970-01-01 was a Thursday. */
    public int dayOfWeek() {
        int d = Math.floorMod(epochDay + 3, 7);
        return d + 1;
    }

    public boolean isWeekend() {
        return dayOfWeek() >= 6;
    }

    public Day plusDays(int n) {
        return new Day(epochDay + n);
    }

    public Day plusBusinessDays(int n) {
        Day d = this;
        int step = n >= 0 ? 1 : -1;
        int left = Math.abs(n);
        while (left > 0) {
            d = d.plusDays(step);
            if (!d.isWeekend()) {
                left--;
            }
        }
        return d;
    }

    /**
     * Business days from this date to {@code later} (weekends skipped), negative when {@code later} is earlier.
     * Settlement windows such as "value date + 2" count business days, not calendar days. O(1): each date maps to
     * a running count of weekdays up to and including it, so a weekend day counts like the Friday before it.
     */
    public int businessDaysUntil(Day later) {
        return later.businessIndex() - businessIndex();
    }

    private int businessIndex() {
        int k = epochDay - 4; // 1970-01-05 was a Monday
        int weeks = Math.floorDiv(k, 7);
        int r = Math.floorMod(k, 7);
        return weeks * 5 + Math.min(r + 1, 5);
    }

    public static int lengthOfMonth(int year, int month) {
        switch (month) {
            case 2:
                boolean leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
                return leap ? 29 : 28;
            case 4: case 6: case 9: case 11:
                return 30;
            default:
                return 31;
        }
    }

    @Override
    public int compareTo(Day o) {
        return Integer.compare(epochDay, o.epochDay);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Day && ((Day) o).epochDay == epochDay;
    }

    @Override
    public int hashCode() {
        return epochDay;
    }

    @Override
    public String toString() {
        int[] c = civil();
        return c[0] + "-" + (c[1] < 10 ? "0" : "") + c[1] + "-" + (c[2] < 10 ? "0" : "") + c[2];
    }
}
