package br.com.buscavet.domain.service;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class OpeningHoursEvaluatorTest {
    private static final ZoneId SP = ZoneId.of("America/Sao_Paulo");

    @Test
    void returnsTrueFor24Hours() {
        ZonedDateTime midnight = ZonedDateTime.of(2026, 12, 4, 3, 0, 0, 0, SP);
        assertEquals(Boolean.TRUE, OpeningHoursEvaluator.isOpenAt("24/7", true, midnight));
        assertEquals(Boolean.TRUE, OpeningHoursEvaluator.isOpenAt("24/7", false, midnight));
    }

    @Test
    void evaluatesWeekdayAndWeekendScheduleAccurately() {
        // 2026-12-04 is a Friday
        ZonedDateTime fridayNoon = ZonedDateTime.of(2026, 12, 4, 12, 0, 0, 0, SP);
        ZonedDateTime fridayNight = ZonedDateTime.of(2026, 12, 4, 21, 0, 0, 0, SP);
        ZonedDateTime sundayNoon = ZonedDateTime.of(2026, 12, 6, 12, 0, 0, 0, SP);

        String schedule = "Mo-Fr 08:00-18:00; Sa 09:00-13:00; Su off";
        assertEquals(Boolean.TRUE, OpeningHoursEvaluator.isOpenAt(schedule, false, fridayNoon));
        assertEquals(Boolean.FALSE, OpeningHoursEvaluator.isOpenAt(schedule, false, fridayNight));
        assertEquals(Boolean.FALSE, OpeningHoursEvaluator.isOpenAt(schedule, false, sundayNoon));
    }

    @Test
    void returnsNullWhenScheduleIsMissingOrUnparseable() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 4, 12, 0, 0, 0, SP);
        assertNull(OpeningHoursEvaluator.isOpenAt(null, false, now));
        assertNull(OpeningHoursEvaluator.isOpenAt("by appointment", false, now));
    }
}
