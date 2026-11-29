package com.slotwise.web;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.slotwise.common.exception.BusinessRuleException;
import com.slotwise.resource.ValidTimeZone;
import com.slotwise.resource.dto.CreateMaintenanceRequest;
import com.slotwise.resource.dto.CreateResourceRequest;
import com.slotwise.resource.dto.DaySchedule;
import com.slotwise.resource.dto.OperatingInterval;
import com.slotwise.resource.dto.ResourceResponse;
import com.slotwise.resource.dto.UpdateMaintenanceRequest;
import com.slotwise.resource.dto.UpdateResourceRequest;
import com.slotwise.resource.dto.WeeklyScheduleRequest;
import com.slotwise.resource.dto.WeeklyScheduleResponse;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Form-backing beans for the resource pages; converted to the same request records the REST API uses. */
final class ResourceForms {

    private static final DateTimeFormatter HOURS = DateTimeFormatter.ofPattern("HH:mm");

    private ResourceForms() {
    }

    /** Used for both creating and editing; the organization is never part of the form. */
    static class ResourceForm {
        @NotBlank @Size(max = 120) private String name;
        @Size(max = 1000) private String description;
        @NotBlank @Size(max = 50) private String category;
        @Size(max = 120) private String location;
        @NotNull @Min(1) @Max(100_000) private Integer capacity;
        @NotBlank @ValidTimeZone private String timeZone = "UTC";

        static ResourceForm from(ResourceResponse resource) {
            ResourceForm form = new ResourceForm();
            form.name = resource.name();
            form.description = resource.description();
            form.category = resource.category();
            form.location = resource.location();
            form.capacity = resource.capacity();
            form.timeZone = resource.timeZone();
            return form;
        }

        CreateResourceRequest toCreateRequest() {
            return new CreateResourceRequest(name, description, category, location, capacity, timeZone);
        }

        UpdateResourceRequest toUpdateRequest() {
            // Empty strings clear optional text fields; the other fields are always present in the form.
            return new UpdateResourceRequest(name, description == null ? "" : description, category,
                    location == null ? "" : location, capacity, timeZone);
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getCategory() { return category; }
        public void setCategory(String category) { this.category = category; }
        public String getLocation() { return location; }
        public void setLocation(String location) { this.location = location; }
        public Integer getCapacity() { return capacity; }
        public void setCapacity(Integer capacity) { this.capacity = capacity; }
        public String getTimeZone() { return timeZone; }
        public void setTimeZone(String timeZone) { this.timeZone = timeZone; }
    }

    /**
     * One text field per weekday, Monday first. Each holds comma-separated intervals such as
     * {@code 09:00-12:00, 13:00-18:00}; blank (or "closed") means the day is closed.
     */
    static class ScheduleForm {
        private List<String> hours = new ArrayList<>(List.of("", "", "", "", "", "", ""));

        static ScheduleForm from(WeeklyScheduleResponse schedule) {
            ScheduleForm form = new ScheduleForm();
            List<String> lines = new ArrayList<>();
            for (DaySchedule day : schedule.days()) {
                lines.add(String.join(", ", day.intervals().stream()
                        .map(i -> HOURS.format(i.opensAt()) + "-" + HOURS.format(i.closesAt())).toList()));
            }
            form.hours = lines;
            return form;
        }

        WeeklyScheduleRequest toRequest() {
            List<DaySchedule> days = new ArrayList<>();
            for (int i = 0; i < 7; i++) {
                DayOfWeek day = DayOfWeek.of(i + 1);
                String text = i < hours.size() && hours.get(i) != null ? hours.get(i).strip() : "";
                if (text.isEmpty() || text.equalsIgnoreCase("closed")) {
                    days.add(new DaySchedule(day, true, List.of()));
                    continue;
                }
                List<OperatingInterval> intervals = new ArrayList<>();
                for (String part : text.split(",")) {
                    intervals.add(parseInterval(day, part.strip()));
                }
                days.add(new DaySchedule(day, false, intervals));
            }
            return new WeeklyScheduleRequest(days);
        }

        private static OperatingInterval parseInterval(DayOfWeek day, String text) {
            String[] parts = text.split("-");
            try {
                if (parts.length != 2) {
                    throw new DateTimeParseException("bad interval", text, 0);
                }
                return new OperatingInterval(LocalTime.parse(parts[0].strip()), LocalTime.parse(parts[1].strip()));
            } catch (DateTimeParseException ex) {
                throw new BusinessRuleException(day.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ": '" + text
                        + "' is not a valid interval. Use HH:mm-HH:mm, e.g. 09:00-12:00, 13:00-18:00.");
            }
        }

        public List<String> getHours() { return hours; }
        public void setHours(List<String> hours) { this.hours = hours; }
    }

    /** Start and end are {@code datetime-local} values, interpreted in the resource's time zone. */
    static class MaintenanceForm {
        @NotBlank @Size(max = 40) private String start;
        @NotBlank @Size(max = 40) private String end;
        @NotBlank @Size(max = 500) private String reason;

        CreateMaintenanceRequest toCreateRequest() {
            return new CreateMaintenanceRequest(start, end, reason);
        }

        UpdateMaintenanceRequest toUpdateRequest() {
            return new UpdateMaintenanceRequest(start, end, reason);
        }

        public String getStart() { return start; }
        public void setStart(String start) { this.start = start; }
        public String getEnd() { return end; }
        public void setEnd(String end) { this.end = end; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }

    static class AssignForm {
        @NotNull private UUID userId;

        public UUID getUserId() { return userId; }
        public void setUserId(UUID userId) { this.userId = userId; }
    }
}
