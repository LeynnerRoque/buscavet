package br.com.buscavet.domain.service;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Evaluates standard OpenStreetMap {@code opening_hours} expressions in America/Sao_Paulo time.
 * Returns {@code null} when the schedule is missing or cannot be evaluated with confidence.
 */
public final class OpeningHoursEvaluator {
    private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");
    private static final Pattern TIME_RANGE = Pattern.compile("(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})");
    private static final Map<String, DayOfWeek> OSM_DAYS = Map.of(
            "mo", DayOfWeek.MONDAY,
            "tu", DayOfWeek.TUESDAY,
            "we", DayOfWeek.WEDNESDAY,
            "th", DayOfWeek.THURSDAY,
            "fr", DayOfWeek.FRIDAY,
            "sa", DayOfWeek.SATURDAY,
            "su", DayOfWeek.SUNDAY);

    private OpeningHoursEvaluator() {
    }

    public static Boolean isOpenNow(String openingHours, boolean confirmed24Hours) {
        return isOpenAt(openingHours, confirmed24Hours, ZonedDateTime.now(BRAZIL_ZONE));
    }

    public static Boolean isOpenAt(String openingHours, boolean confirmed24Hours, ZonedDateTime dateTime) {
        if (confirmed24Hours) {
            return Boolean.TRUE;
        }
        if (openingHours == null || openingHours.isBlank()) {
            return null;
        }
        String normalized = openingHours.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains("24/7") || normalized.equals("00:00-24:00") || normalized.contains("24 hours")) {
            return Boolean.TRUE;
        }

        DayOfWeek today = dateTime.getDayOfWeek();
        LocalTime now = dateTime.toLocalTime();
        String[] rules = normalized.split(";");
        boolean matchedAnyRule = false;
        boolean open = false;

        for (String rawRule : rules) {
            String rule = rawRule.trim();
            if (rule.isEmpty()) continue;

            Set<DayOfWeek> days = parseDays(rule);
            if (!days.isEmpty() && !days.contains(today)) {
                matchedAnyRule = true;
                continue;
            }
            if (rule.endsWith("off") || rule.contains("closed")) {
                matchedAnyRule = true;
                open = false;
                continue;
            }

            Matcher matcher = TIME_RANGE.matcher(rule);
            while (matcher.find()) {
                matchedAnyRule = true;
                int startHour = Integer.parseInt(matcher.group(1));
                int startMin = Integer.parseInt(matcher.group(2));
                int endHour = Integer.parseInt(matcher.group(3));
                int endMin = Integer.parseInt(matcher.group(4));
                if (startHour > 23 || startMin > 59 || endHour > 24 || endMin > 59) {
                    continue;
                }
                int nowMinutes = now.getHour() * 60 + now.getMinute();
                int startMinutes = startHour * 60 + startMin;
                int endMinutes = endHour == 24 ? 24 * 60 : endHour * 60 + endMin;

                if (startMinutes <= endMinutes) {
                    if (nowMinutes >= startMinutes && nowMinutes < endMinutes) {
                        open = true;
                    }
                } else {
                    // Overnight window (e.g., 20:00-06:00)
                    if (nowMinutes >= startMinutes || nowMinutes < endMinutes) {
                        open = true;
                    }
                }
            }
        }
        return matchedAnyRule ? open : null;
    }

    private static Set<DayOfWeek> parseDays(String rule) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        int firstDigit = -1;
        for (int i = 0; i < rule.length(); i++) {
            if (Character.isDigit(rule.charAt(i))) {
                firstDigit = i;
                break;
            }
        }
        String prefix = (firstDigit > 0 ? rule.substring(0, firstDigit) : rule)
                .replaceAll("\\b(off|closed)\\b", "")
                .trim();
        if (prefix.isEmpty()) {
            return days;
        }
        for (String part : prefix.split(",")) {
            String token = part.trim();
            if (token.contains("-")) {
                String[] bounds = token.split("-");
                if (bounds.length == 2) {
                    DayOfWeek start = OSM_DAYS.get(bounds[0].trim());
                    DayOfWeek end = OSM_DAYS.get(bounds[1].trim());
                    if (start != null && end != null) {
                        int s = start.getValue();
                        int e = end.getValue();
                        for (int step = 0; step < 7; step++) {
                            int current = ((s - 1 + step) % 7) + 1;
                            days.add(DayOfWeek.of(current));
                            if (current == e) break;
                        }
                    }
                }
            } else {
                DayOfWeek day = OSM_DAYS.get(token);
                if (day != null) {
                    days.add(day);
                }
            }
        }
        return days;
    }
}
