package com.slotwise.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import com.slotwise.organization.MembershipStatus;
import com.slotwise.organization.Role;

class ReservationCancellationIT extends ReservationIntegrationTest {

    private UUID alice, bob, carol, dan, orgA, lab;
    private MockHttpSession aliceS, bobS, carolS, danS;

    @BeforeEach
    void fixtures() throws Exception {
        alice = registerUser("alice@example.com");
        bob = registerUser("bob@example.com");
        carol = registerUser("carol@example.com");
        dan = registerUser("dan@example.com");
        orgA = createOrganization(alice, "org-a");
        addMember(orgA, bob, Role.USER);
        addMember(orgA, carol, Role.USER);
        addMember(orgA, dan, Role.RESOURCE_MANAGER);
        lab = createResource(orgA, "Lab");
        assign(orgA, lab, dan);
        openAllWeek(lab, "00:00", "23:59");
        aliceS = login("alice@example.com");
        bobS = login("bob@example.com");
        carolS = login("carol@example.com");
        danS = login("dan@example.com");
    }

    private static Instant soon(long minutes) {
        return Instant.now().plus(minutes, ChronoUnit.MINUTES);
    }

    @Test
    void theOwnerCancelsAndTheRecordIsKeptWithWhoWhenAndWhy() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        postAs(bobS, "/api/v1/reservations/" + id + "/cancel", "{\"reason\":\"Plans changed\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED")).andExpect(jsonPath("$.cancelledAt").exists())
                .andExpect(jsonPath("$.cancellationReason").value("Plans changed")).andExpect(jsonPath("$.canCancel").value(false));

        assertThat(jdbc.queryForObject("select cancelled_by from reservations where id = ?", UUID.class, id)).isEqualTo(bob);
        assertThat(jdbc.queryForObject("select count(*) from reservations where id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void cancellingWithoutABodyWorks() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/reservations/" + id + "/cancel").session(bobS)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void cancellingTwiceIsAHarmlessNoOp() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));
        postAs(bobS, "/api/v1/reservations/" + id + "/cancel", "{\"reason\":\"first\"}").andExpect(status().isOk());
        Instant firstCancelledAt = jdbc.queryForObject("select cancelled_at from reservations", java.sql.Timestamp.class).toInstant();

        postAs(bobS, "/api/v1/reservations/" + id + "/cancel", "{\"reason\":\"second\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED")).andExpect(jsonPath("$.cancellationReason").value("first"));

        assertThat(jdbc.queryForObject("select cancelled_at from reservations", java.sql.Timestamp.class).toInstant())
                .isEqualTo(firstCancelledAt);
    }

    @Test
    void ownersCannotCancelInsideTheCutoffButAdministratorsCan() throws Exception {
        UUID soon = insertConfirmed(orgA, lab, bob, soon(30), soon(90));   // default cutoff: 60 minutes

        postAs(bobS, "/api/v1/reservations/" + soon + "/cancel", "{}").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("60 minutes before")));
        assertThat(reservationRepository.findById(soon).orElseThrow().isConfirmed()).isTrue();

        postAs(aliceS, "/api/v1/reservations/" + soon + "/cancel", "{\"reason\":\"Room needed\"}").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select cancelled_by from reservations where id = ?", UUID.class, soon)).isEqualTo(alice);
    }

    @Test
    void ownersCanCancelOutsideTheCutoff() throws Exception {
        UUID later = insertConfirmed(orgA, lab, bob, soon(180), soon(240));

        postAs(bobS, "/api/v1/reservations/" + later + "/cancel", "{}").andExpect(status().isOk());
    }

    @Test
    void aConfiguredCutoffIsHonoured() throws Exception {
        policyRepository.saveAndFlush(new ReservationPolicy(lab, new ReservationPolicy.Rules(30, 240, 30, 30, 0, 0, 3), null));
        UUID imminent = insertConfirmed(orgA, lab, bob, soon(5), soon(65));

        postAs(bobS, "/api/v1/reservations/" + imminent + "/cancel", "{}").andExpect(status().isOk());
    }

    @Test
    void finishedReservationsCannotBeCancelledByAnyone() throws Exception {
        UUID past = insertConfirmed(orgA, lab, bob, soon(-180), soon(-120));

        postAs(bobS, "/api/v1/reservations/" + past + "/cancel", "{}").andExpect(status().isUnprocessableEntity());
        postAs(aliceS, "/api/v1/reservations/" + past + "/cancel", "{}").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(containsString("ended")));
    }

    @Test
    void otherUsersAndResourceManagersCannotCancelSomeoneElsesReservation() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        postAs(carolS, "/api/v1/reservations/" + id + "/cancel", "{}").andExpect(status().isForbidden());
        postAs(danS, "/api/v1/reservations/" + id + "/cancel", "{}").andExpect(status().isForbidden()); // assigned manager
        postAs(carolS, "/api/v1/reservations/" + UUID.randomUUID() + "/cancel", "{}").andExpect(status().isForbidden());

        assertThat(reservationRepository.findById(id).orElseThrow().isConfirmed()).isTrue();
    }

    @Test
    void anInactiveMemberCannotCancelEvenTheirOwnReservation() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        setMembership(orgA, bob, Role.USER, MembershipStatus.INACTIVE);

        postAs(bobS, "/api/v1/reservations/" + id + "/cancel", "{}").andExpect(status().isForbidden());
    }

    @Test
    void anAdministratorCancelsAnyReservationInTheirOrganization() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        postAs(aliceS, "/api/v1/reservations/" + id + "/cancel", "{}").andExpect(status().isOk());

        getAs(bobS, "/api/v1/reservations/" + id).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void cancellationShowsUpInTheCancelledViewAndFreesAvailability() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));
        postAs(bobS, "/api/v1/reservations/" + id + "/cancel", "{}").andExpect(status().isOk());

        getAs(bobS, "/api/v1/reservations/me?view=CANCELLED").andExpect(jsonPath("$.content", hasSize(1)));
        getAs(bobS, "/api/v1/reservations/me?view=UPCOMING").andExpect(jsonPath("$.content", hasSize(0)));
        getAs(bobS, "/api/v1/resources/" + lab + "/availability?date=" + day(2)).andExpect(jsonPath("$.reserved", hasSize(0)));
    }

    @Test
    void deactivatingAResourceKeepsItsReservationHistory() throws Exception {
        UUID id = bookOk(bobS, lab, at(2, "10:00"), at(2, "11:00"));

        patchAs(aliceS, "/api/v1/resources/" + lab + "/status", "{\"status\":\"INACTIVE\"}").andExpect(status().isOk());

        assertThat(jdbc.queryForObject("select count(*) from reservations where id = ?", Integer.class, id)).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("delete from resources where id = ?", lab))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
