package com.slotwise.web;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Form beans for the booking pages. Local date and times are combined and interpreted in the resource's zone. */
final class ReservationForms {

    private ReservationForms() {
    }

    static class BookingForm {
        @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) private LocalDate date;
        @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) private LocalTime start;
        @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) private LocalTime end;
        /** Generated when the form is rendered, so a double submit of the same form is an idempotent retry. */
        @NotBlank @Size(max = 100) private String idempotencyKey = UUID.randomUUID().toString();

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
        public String getIdempotencyKey() { return idempotencyKey; }
        public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    }
}
