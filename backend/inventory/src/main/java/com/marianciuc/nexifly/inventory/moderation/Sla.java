package com.marianciuc.nexifly.inventory.moderation;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZonedDateTime;

import com.marianciuc.nexifly.commons.time.NexlifyTime;

/** Moderation SLA: 2 working days from submission (vault 33 §5, flow 47 §4), weekends skipped (Europe/Warsaw). */
public final class Sla {

    public static final int WORKING_DAYS = 2;

    private Sla() {
    }

    public static Instant dueAt(Instant submittedAt) {
        ZonedDateTime t = submittedAt.atZone(NexlifyTime.ZONE);
        int added = 0;
        while (added < WORKING_DAYS) {
            t = t.plusDays(1);
            if (t.getDayOfWeek() != DayOfWeek.SATURDAY && t.getDayOfWeek() != DayOfWeek.SUNDAY) {
                added++;
            }
        }
        return t.toInstant();
    }
}
