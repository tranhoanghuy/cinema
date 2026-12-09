package com.cinetix.booking.infrastructure.rest;

import com.cinetix.common.domain.valueobject.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** A7: combo prices come from cinema-service's catalog endpoint. */
class CinemaComboRestAdapterTest {

    private MockRestServiceServer server;
    private CinemaComboRestAdapter adapter;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new CinemaComboRestAdapter(builder, "http://cinema:8085");
    }

    @Test
    void activeComboPrices_readsCatalogEnvelope() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        server.expect(requestTo("http://cinema:8085/api/v1/cinemas/combos"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess("""
                {"success":true,"data":[
                  {"id":"%s","name":"Combo 1","price":80000,"active":true},
                  {"id":"%s","name":"Nước ngọt","price":35000,"active":true}]}
                """.formatted(a, b), MediaType.APPLICATION_JSON));

        assertThat(adapter.activeComboPrices())
            .containsEntry(a, Money.ofVnd(80_000))
            .containsEntry(b, Money.ofVnd(35_000))
            .hasSize(2);
    }

    @Test
    void activeComboPrices_catalogDown_throws_soBookingFailsClosed() {
        server.expect(requestTo("http://cinema:8085/api/v1/cinemas/combos")).andRespond(withServerError());

        assertThatThrownBy(adapter::activeComboPrices).isInstanceOf(RuntimeException.class);
    }
}
