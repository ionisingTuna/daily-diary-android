package dev.ionisingtuna.dailydiary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;
import org.junit.Test;

public class DiaryTextTest {
    @Test public void normalizesTagsAndRemovesCaseInsensitiveDuplicates() {
        assertEquals("Travel, Coffee, good day", DiaryText.tags(" #Travel, travel, , Coffee, good day "));
    }
    @Test public void limitsTagsWithoutSplittingSupplementaryCharacters() {
        String plant = "🌿";
        assertEquals(plant.repeat(40), DiaryText.tags(plant.repeat(45)));
        assertEquals(12, DiaryText.tags("a,b,c,d,e,f,g,h,i,j,k,l,m,n").split(", ").length);
    }
    @Test public void searchTreatsSqlWildcardsLiterally() {
        assertEquals("%50\\%\\_x\\\\%", DiaryText.likePattern("50%_x\\"));
    }
    @Test public void wordCountSkipsPunctuationAndEmoji() {
        assertEquals(3, DiaryText.words("\nHello, café 🌿 2026!", Locale.US));
    }
    @Test public void calendarRespectsWeekStartsAndLeapDay() {
        YearMonth leap = YearMonth.of(2024, 2);
        var us = DiaryText.calendarCells(leap, Locale.US);
        assertEquals(42, us.size());
        assertEquals(LocalDate.of(2024, 1, 28), us.get(0));
        var german = DiaryText.calendarCells(leap, Locale.GERMANY);
        assertEquals(LocalDate.of(2024, 1, 29), german.get(0));
        assertTrue(german.contains(LocalDate.of(2024, 2, 29)));
    }
}
