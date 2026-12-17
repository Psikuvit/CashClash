package me.psikuvit.cashClash.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class FormatUtils {

    private FormatUtils() {
        throw new AssertionError("Nope.");
    }

    public static String formatTime(int seconds) {
        if (seconds < 0) seconds = 0;
        int minutes = seconds / 60;
        int secs = seconds % 60;
        return String.format("%d:%02d", minutes, secs);
    }

    /**
     * A number with at most {@code decimals} decimals and no trailing zeros: 6.5, 8.
     */
    public static String formatDecimal(double value, int decimals) {
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP);
        return rounded.signum() == 0 ? "0" : rounded.stripTrailingZeros().toPlainString();
    }

    public static String formatMillis(long millis) {
        if (millis <= 0) {
            return "0:00";
        }
        return formatTime((int) Math.ceil(millis / 1000.0));
    }
}
