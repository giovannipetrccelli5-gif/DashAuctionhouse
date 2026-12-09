package xyz.dashsmp.auction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

final class Prices {
    private Prices() {}
    static double parse(String raw, double min, double max) {
        String input = raw.trim().toLowerCase(Locale.ROOT);
        if (!input.matches("[0-9]{1,16}(\\.[0-9]{1,8})?[kmbt]?")) throw new IllegalArgumentException("Invalid price.");
        int power = switch (input.charAt(input.length()-1)) {
            case 'k' -> 3; case 'm' -> 6; case 'b' -> 9; case 't' -> 12; default -> 0;
        };
        if (power != 0) input = input.substring(0,input.length()-1);
        BigDecimal value = new BigDecimal(input).scaleByPowerOfTen(power).setScale(2,RoundingMode.UNNECESSARY);
        if (value.signum() <= 0 || value.compareTo(BigDecimal.valueOf(min)) < 0 || value.compareTo(BigDecimal.valueOf(max)) > 0)
            throw new IllegalArgumentException("Price outside allowed range.");
        return value.doubleValue();
    }
}
