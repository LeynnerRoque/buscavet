package br.com.buscavet.domain.model.enums;

/**
 * Structured occurrence types recorded for future accountability / penalty policy evaluation.
 * No automatic financial penalties or charges are applied.
 */
public enum ScheduleOccurrenceType {
    VET_INITIAL_REJECT,
    VET_DECLINED_AFTER_ACCEPT,
    TUTOR_CANCELLED_IN_WINDOW,
    TUTOR_CANCELLED_CONFIRMED,
    TUTOR_CANCELLED_NEAR_START,
    VET_CANCELLED_CONFIRMED,
    TUTOR_NO_SHOW,
    VET_NO_SHOW
}
