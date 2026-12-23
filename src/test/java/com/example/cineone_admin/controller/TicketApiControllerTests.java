package com.example.cineone_admin.controller;

import com.example.cineone_admin.controller.api.TicketApiController;
import com.example.cineone_admin.entity.Ticket;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.repository.TicketRepository;
import com.example.cineone_admin.repository.UserRepository;
import com.example.cineone_admin.service.TicketService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TicketApiControllerTests {
    @Mock UserRepository users;
    @Mock TicketRepository tickets;
    @InjectMocks TicketService service;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @CsvSource({"HISTORY,-1", "UPCOMING,1"})
    void ticketListIncludesBothShowtimeAndDisplayTime(String tab, int days) throws Exception {
        var user = new User();
        user.setUserId(1L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("1", null, List.of()));
        when(users.findById(1L)).thenReturn(Optional.of(user));

        var date = LocalDate.now().plusDays(days);
        var displayDate = date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        var ticket = new Ticket();
        ticket.setShowtimeStart(date.atTime(9, 5));
        when(tickets.findByBooking_User_UserIdOrderByShowtimeStartAsc(1L)).thenReturn(List.of(ticket));

        var mvc = MockMvcBuilders.standaloneSetup(new TicketApiController(service)).build();
        mvc.perform(get("/api/v1/tickets/my-tickets").param("tab", tab))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].showtime").value(date + " 09:05:00"))
                .andExpect(jsonPath("$.data[0].showDate").value(displayDate))
                .andExpect(jsonPath("$.data[0].showDateTime").value("09:05 - " + displayDate))
                .andExpect(jsonPath("$.data[0].showTime").value("09:05"));
    }
}
