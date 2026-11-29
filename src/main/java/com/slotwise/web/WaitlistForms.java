package com.slotwise.web;

import java.time.LocalDate;
import java.time.LocalTime;

import org.springframework.format.annotation.DateTimeFormat;

import jakarta.validation.constraints.NotNull;

/** Form bean for the waitlist pages. Local date and times are combined and interpreted in the resource's zone. */
final class WaitlistForms {

    private WaitlistForms() {
    }

    static class JoinForm {
        @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) private LocalDate date;
        @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) private LocalTime start;
        @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) private LocalTime end;

        String startText() {
            return date + "T" + start;
        }

        String endText() {
            return date + "T" + end;
        }

        public LocalDate getDate() { return date; }
        public void setDate(LocalDate date) { this.date = date; }
        public LocalTime getStart() { return start; }
        public void setStart(LocalTime start) { this.start = start; }
        public LocalTime getEnd() { return end; }
        public void setEnd(LocalTime end) { this.end = end; }
    }
}
