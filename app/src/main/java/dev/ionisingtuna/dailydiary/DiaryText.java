package dev.ionisingtuna.dailydiary;

import java.text.BreakIterator;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class DiaryText {
    static final int MAX_BODY = 50_000;
    static final int MAX_TITLE = 140;
    static final int MAX_TAGS = 12;
    private DiaryText() {}

    static String tags(String raw) {
        Map<String, String> unique = new LinkedHashMap<>();
        for (String part : raw.split("[,]")) {
            String tag = part.trim().replaceFirst("^#+\\s*", "");
            if (tag.isEmpty()) continue;
            int length = tag.codePointCount(0, tag.length());
            if (length > 40) tag = tag.substring(0, tag.offsetByCodePoints(0, 40));
            unique.putIfAbsent(tag.toLowerCase(Locale.ROOT), tag);
            if (unique.size() == MAX_TAGS) break;
        }
        return String.join(", ", unique.values());
    }

    static int words(String text, Locale locale) {
        BreakIterator it = BreakIterator.getWordInstance(locale);
        it.setText(text);
        int count = 0;
        for (int start = it.first(), end = it.next(); end != BreakIterator.DONE; start = end, end = it.next()) {
            for (int i = start; i < end;) {
                int c = text.codePointAt(i);
                if (Character.isLetterOrDigit(c)) { count++; break; }
                i += Character.charCount(c);
            }
        }
        return count;
    }

    // SQLite LIKE wildcards should be typed literally when searching diary text.
    static String likePattern(String input) {
        return "%" + input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    static List<LocalDate> calendarCells(YearMonth month, Locale locale) {
        LocalDate first = month.atDay(1);
        int firstDay = WeekFields.of(locale).getFirstDayOfWeek().getValue();
        LocalDate start = first.minusDays(Math.floorMod(first.getDayOfWeek().getValue() - firstDay, 7));
        List<LocalDate> days = new ArrayList<>(42);
        for (int i = 0; i < 42; i++) days.add(start.plusDays(i));
        return days;
    }
}
